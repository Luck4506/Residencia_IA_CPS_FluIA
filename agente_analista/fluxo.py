"""Orquestra uma análise e a revisão de uma ocorrência autorizada."""

from collections.abc import Callable
from datetime import datetime
from hashlib import sha256
import json
from zoneinfo import ZoneInfo

from agente_analista.perfil.checkins import horario_no_fuso, resumo_exibivel, sinais_para_parecer
from agente_analista.contexto import consultar_perfil
from agente_analista.perfil.historico import AlertaObservado, RodadaMonitor
from agente_analista.integracao_android import EntradaMonitor, analisar_entrada, limitacao_vigente
from agente_analista.perfil.contrato import BasePerfisMock, ConsultaPerfis, consentimento_ativo
from agente_analista.perfil.cadastro import BasePerfisLocal
from agente_acao.integracao_analista import montar_entrada_acao, propor_com_rag
from agente_analista.agente import AgenteAnalista
from agente_analista.uso_android import janela_android


def bloqueio_atual(analise: dict, perfis: ConsultaPerfis, agora: Callable[[], datetime]) -> tuple[datetime, dict | None]:
    # Um cadastro pode ser atualizado enquanto o Ollama elabora seu parecer.
    atual = consultar_perfil(analise['usuario_id'], perfis)
    instante = agora()
    if atual != analise['contexto']['perfil']:
        return instante, {
            'codigo': 'perfil_alterado',
            'justificativa': 'O cadastro mudou ou ficou indisponível. Inicie uma nova análise.',
        }
    regra = limitacao_vigente(analise, instante)
    if regra:
        return instante, {
            'codigo': 'bloqueado_por_limitacao_do_usuario',
            'justificativa': regra.descricao,
            'limitacao_id': regra.id,
        }
    return instante, None


def registrar_ocorrencia(
    base: BasePerfisLocal, entrada: EntradaMonitor, resultado_analise: dict,
) -> RodadaMonitor | None:
    analise = resultado_analise['analise']
    contexto = analise['contexto']
    uso = contexto['uso_android']
    if (
        not consentimento_ativo(contexto['perfil'], 'analisar_uso_android')
        or uso['status'] in {'dados_invalidos', 'acesso_negado'} or uso.get('pacotes_conflitantes')
    ):
        return None

    cadastro = base.ler(entrada.alerta.usuario_id)
    if cadastro is None or not cadastro.monitor.autorizado:
        return None

    evento = entrada.alerta.evento_aplicativo
    evidencias = {
        'janela': janela_android(entrada.alerta.periodo_uso),
        'estado': uso['status'],
        'precisao': uso.get('precisao'),
        'duracao_ms': next((
            app['duracao_ms'] for app in uso.get('aplicativos', []) if evento and app['pacote'] == evento.pacote
        ), None),
        'aberturas': evento.aberturas if evento else None,
        'aberturas_apos_notificacao': evento.aberturas_apos_notificacao if evento else None,
        'foco': {
            chave: entrada.alerta.indicadores.get(chave)
            for chave in ('minutos_distraidos', 'limite_distracao')
        } if entrada.alerta.script_origem == 'monitor_foco' else None,
    }
    impressao = sha256(json.dumps(evidencias, sort_keys=True).encode()).hexdigest()
    alerta = AlertaObservado(
        alerta_id=entrada.alerta_id, ocorrido_em=entrada.alerta.horario_alerta, fuso=entrada.fuso,
        tipo=evento.tipo if evento else ('monitor_foco' if entrada.alerta.script_origem == 'monitor_foco' else None),
        pacote=evento.pacote if evento else None,
        origem=uso.get('origem'), impressao_evidencia=impressao,
    )
    return base.registrar_alerta(
        entrada.alerta.usuario_id, alerta, confirmado=resultado_analise['diagnostico']['status'] == 'confirmado',
    )


def _motivo_para_encerrar(diagnostico: dict, bloqueio: dict | None, perfil: dict) -> dict | None:
    """Aplica as condições de saída na ordem em que o Analista as verifica."""
    if diagnostico['status'] != 'confirmado':
        return {'encaminhamento': 'encerrar_sem_proposta'}
    if bloqueio:
        motivo = {
            'encaminhamento': bloqueio['codigo'],
            'motivo_encaminhamento': bloqueio['justificativa'],
        }
        if 'limitacao_id' in bloqueio:
            motivo['limitacao_id'] = bloqueio['limitacao_id']
        return motivo
    if diagnostico['llm']['status'] != 'ok':
        return {'encaminhamento': 'falha_na_sintese'}
    # As redes fornecem estimativas. A decisão contextual vem do parecer.
    if diagnostico['avaliacao_uso'] != 'merece_atencao':
        return {'encaminhamento': 'parecer_sem_indicacao_para_acao'}
    if not consentimento_ativo(perfil, 'consultar_acao'):
        return {
            'encaminhamento': 'bloqueado_por_consentimento',
            'motivo_encaminhamento': 'O perfil não autoriza consulta à Ação.',
        }
    return None


def _revisar_proposta(
    resultado_analise: dict, proposta: dict, trechos_acao: list[dict], *,
    perfis: ConsultaPerfis, agora: Callable[[], datetime],
    revisar: Callable[[dict, dict, list[dict]], dict],
) -> dict:
    analise = resultado_analise['analise']
    # A proposta e a revisão podem demorar o suficiente para entrar no horário de silêncio.
    _, bloqueio = bloqueio_atual(analise, perfis, agora)
    if bloqueio:
        return {'decisao': 'recusada', **bloqueio}

    avaliacao = revisar(resultado_analise, proposta, trechos_acao)
    if avaliacao['decisao'] == 'aceita':
        _, bloqueio = bloqueio_atual(analise, perfis, agora)
        if bloqueio:
            return {'decisao': 'recusada', **bloqueio}
    return avaliacao


def executar_fluxo(
    entrada: EntradaMonitor,
    *,
    agora: Callable[[], datetime],
    analista: AgenteAnalista,
    propor: Callable[[dict], tuple[dict | None, list[dict], str]] = propor_com_rag,
    perfis: ConsultaPerfis,
    revisar: Callable[[dict, dict, list[dict]], dict],
    exigir_busca_hibrida: bool = False,
    registrar_contexto: bool = False,
) -> dict:
    """Recebe uma ocorrência, consulta a Ação quando permitido e registra a revisão."""
    resultado_analise = analisar_entrada(entrada, perfis)
    if resultado_analise['status'] == 'rejeitado':
        return resultado_analise

    analise = resultado_analise['analise']
    uso = analise['contexto']['uso_android']
    consulta_perfil = analise['contexto']['perfil']
    if entrada.alerta.script_origem == 'android_local_monitor' and not consentimento_ativo(
        consulta_perfil, 'monitorar_uso_android',
    ):
        raise PermissionError('A autorização do monitor mudou.')

    diagnostico_base = resultado_analise['diagnostico']
    resumo_inicial = analise['contexto'].get('checkins', {})
    sinais_parecer = {}
    sinais_enviados = {}
    consulta_iniciada = False
    base_local = perfis if getattr(perfis, 'registrar_alerta', None) is not None else None
    usuario = entrada.alerta.usuario_id
    rodada_monitor = None
    erro_monitor = None
    dias_recorrencia_enviados = None
    medicoes_enviadas = {}
    automatico = entrada.alerta.script_origem == 'android_local_monitor'
    if base_local is not None:
        try:
            rodada_monitor = registrar_ocorrencia(base_local, entrada, resultado_analise)
        except (ValueError, OverflowError):
            return {
                'status': 'rejeitado',
                'erros': [{
                    'campo': 'alerta_id', 'codigo': 'alerta_monitor_incompativel',
                    'mensagem': 'Confira o identificador e os dados do alerta para este histórico.',
                }],
            }
        except OSError:
            erro_monitor = 'falha_historico_monitor'

    def consultar_recorrencia(*, para_acao: bool = False) -> int | None:
        if base_local is not None and rodada_monitor is not None:
            try:
                return base_local.recorrencia_monitor(usuario, rodada_monitor, para_acao=para_acao)
            except (ValueError, OSError):
                return None
        return None

    def consultar_medicoes(*, para_acao: bool = False) -> dict:
        if automatico and base_local is not None:
            return base_local.resumo_medicoes(usuario, entrada, para_acao=para_acao)
        return {}

    medicoes_parecer = consultar_medicoes()

    def consultar_checkins_atuais() -> tuple[dict, dict]:
        if not resumo_inicial:
            return consulta_perfil, {}
        referencia = horario_no_fuso(entrada.alerta.horario_alerta, ZoneInfo(entrada.fuso))
        atual = consultar_perfil(entrada.alerta.usuario_id, perfis, referencia_checkins=referencia)
        return atual, atual.pop('checkins', {})

    def personalizacao_vigente(resumo: dict, sinais: dict) -> bool:
        return (
            resumo.get('_revisao_personalizacao') == resumo_inicial.get('_revisao_personalizacao')
            and sinais_para_parecer(resumo) == sinais
        )

    def confirmar_sinais_para_parecer(sinais: dict) -> bool:
        nonlocal sinais_parecer
        _, resumo = consultar_checkins_atuais()
        if not personalizacao_vigente(resumo, sinais):
            return False
        sinais_parecer = sinais
        return True

    diagnostico = analista.completar_diagnostico(
        resultado_analise, entrada.dados_redes, confirmar_sinais=confirmar_sinais_para_parecer,
        medicoes_anteriores=medicoes_parecer, exigir_busca_hibrida=exigir_busca_hibrida,
        fuso_observado=entrada.fuso, registrar_contexto=registrar_contexto,
    )['diagnostico']
    if diagnostico['status'] == 'confirmado':
        instante, bloqueio = bloqueio_atual(analise, perfis, agora)
    else:
        instante, bloqueio = agora(), None
    diagnostico_id = f'diag_{entrada.alerta_id}'
    resultado = {
        'diagnostico_id': diagnostico_id,
        'alerta_id': entrada.alerta_id,
        'gerado_em': instante.isoformat(),
        'simulado': isinstance(perfis, BasePerfisMock) or entrada.relatorio_uso.get('source') == 'SIMULATED',
        'perfil': {'status': consulta_perfil['status']},
        'uso_android': {campo: uso[campo] for campo in ('status', 'origem', 'precisao') if campo in uso},
        'diagnostico': diagnostico,
    }

    def repasse_vigente(perfil: dict, resumo: dict) -> bool:
        return (
            consentimento_ativo(perfil, 'consultar_acao')
            and resumo.get('repasse_autorizado', False)
            and resumo.get('_revisao_repasse') == resumo_inicial.get('_revisao_repasse')
            and personalizacao_vigente(resumo, sinais_parecer)
        )

    def contexto_da_proposta_vigente(perfil: dict, resumo: dict) -> bool:
        if sinais_enviados:
            return repasse_vigente(perfil, resumo)
        return not sinais_parecer or personalizacao_vigente(resumo, sinais_parecer)

    def descartar_resposta_acao(codigo: str = 'contexto_checkins_alterado') -> None:
        for campo in ('proposta', 'sem_acao', 'avaliacao', 'erro_acao'):
            resultado.pop(campo, None)
        diagnostico.update(
            encaminhamento=codigo,
            motivo_encaminhamento='A autorização ou os sinais para a proposta mudaram durante a rodada.',
        )

    def registrar_desfecho_monitor() -> None:
        if base_local is None or rodada_monitor is None:
            return

        if rodada_monitor.novo:
            dias_repassados = dias_recorrencia_enviados if consulta_iniciada else None
            try:
                compativel = base_local.finalizar_alerta(
                    usuario, rodada_monitor, resultado, dias_repassados=dias_repassados,
                )
            except (ValueError, OSError):
                if dias_repassados is not None:
                    descartar_resposta_acao('contexto_monitor_alterado')
                resultado['monitor'] = {'status': 'falha_registro_decisao'}
                return
            if not compativel:
                descartar_resposta_acao('contexto_monitor_alterado')

        dias = consultar_recorrencia()
        if dias is not None:
            resultado['monitor'] = {
                'status': 'registrado' if rodada_monitor.novo else 'duplicado',
                'dias_confirmados': dias,
                'adesao': rodada_monitor.registro.adesao,
            }

    def concluir() -> dict:
        # O consentimento pode mudar durante a síntese, a proposta ou sua revisão.
        atual, resumo = consultar_checkins_atuais()
        diagnostico.pop('checkins', None)
        parecer_revogado = bool(sinais_parecer) and not personalizacao_vigente(resumo, sinais_parecer)
        if resumo:
            diagnostico['checkins'] = resumo_exibivel(resumo, incluir_orientacao=not parecer_revogado)
        if parecer_revogado:
            diagnostico.pop('sintese_validada', None)
            if 'contexto_sintese' in diagnostico:
                diagnostico['contexto_sintese']['checkins'] = {'status': 'autorizacao_alterada'}
            diagnostico.update(
                texto=diagnostico_base['texto'], avaliacao_uso='inconclusivo',
                llm={'status': 'dispensado'}, referencias_ctbia=[],
            )
        if consulta_iniciada and (
            medicoes_parecer != consultar_medicoes()
            or medicoes_enviadas and medicoes_enviadas != consultar_medicoes(para_acao=True)
        ):
            descartar_resposta_acao('contexto_monitor_alterado')
        if consulta_iniciada and not contexto_da_proposta_vigente(atual, resumo):
            descartar_resposta_acao()
        if consulta_iniciada and dias_recorrencia_enviados is not None:
            if consultar_recorrencia(para_acao=True) != dias_recorrencia_enviados:
                descartar_resposta_acao('contexto_monitor_alterado')
        registrar_desfecho_monitor()
        return resultado

    if erro_monitor is not None:
        diagnostico.update(
            encaminhamento=erro_monitor,
            motivo_encaminhamento='Confira o identificador do alerta e o armazenamento do perfil.',
        )
        return concluir()
    if rodada_monitor is not None and not rodada_monitor.novo:
        diagnostico['encaminhamento'] = 'alerta_ja_registrado'
        return concluir()

    impedimento = _motivo_para_encerrar(diagnostico, bloqueio, consulta_perfil)
    if impedimento:
        diagnostico.update(impedimento)
        return concluir()

    atual, resumo = consultar_checkins_atuais()
    if atual != consulta_perfil:
        diagnostico.update(
            encaminhamento='perfil_alterado',
            motivo_encaminhamento='O cadastro mudou ou ficou indisponível. Inicie uma nova análise.',
        )
        return concluir()
    if sinais_parecer and not personalizacao_vigente(resumo, sinais_parecer):
        diagnostico.update(
            encaminhamento='contexto_checkins_alterado',
            motivo_encaminhamento='A autorização ou os sinais usados no parecer mudaram. Inicie uma nova análise.',
        )
        return concluir()
    if sinais_parecer and resumo_inicial.get('repasse_autorizado') and repasse_vigente(atual, resumo):
        sinais_enviados = sinais_parecer
    if medicoes_parecer != consultar_medicoes():
        diagnostico.update(encaminhamento='contexto_monitor_alterado')
        return concluir()
    medicoes_enviadas = consultar_medicoes(para_acao=True) if medicoes_parecer else {}
    dias_recorrencia_enviados = None if automatico else consultar_recorrencia(para_acao=True)
    if sinais_enviados or medicoes_enviadas or dias_recorrencia_enviados is not None:
        # A releitura do perfil pode ter cruzado o início do silêncio.
        instante = agora()
        resultado['gerado_em'] = instante.isoformat()
        regra = limitacao_vigente(analise, instante)
        if regra:
            diagnostico.update(
                encaminhamento='bloqueado_por_limitacao_do_usuario',
                motivo_encaminhamento=regra.descricao, limitacao_id=regra.id,
            )
            return concluir()

    hora_local = instante.astimezone(ZoneInfo(entrada.fuso))
    # Um parecer personalizado pode mencionar os check-ins. Envie só os fatos e o agregado autorizado.
    texto_acao = diagnostico_base['texto'] if sinais_parecer or medicoes_parecer else diagnostico['texto']
    entrada_acao = montar_entrada_acao(
        analise, diagnostico_id, texto_acao, avaliado_em=hora_local.isoformat(),
        sinais_checkins=sinais_enviados, dias_recorrencia_monitor=dias_recorrencia_enviados,
        medicoes_anteriores=medicoes_enviadas,
    )
    diagnostico['encaminhamento'] = 'avaliar_proposta'
    consulta_iniciada = True
    try:
        proposta, chunks, justificativa = propor(entrada_acao)
    except Exception as erro:
        # Exceções de bibliotecas podem carregar o conteúdo enviado ou caminhos locais.
        resultado['erro_acao'] = (
            f'Falha na consulta local à Ação ({type(erro).__name__}). '
            'Confira o índice da Ação, as dependências, o cache de embeddings e o Ollama local.'
        )
        return concluir()

    ids_chunks = [chunk['id'] for chunk in chunks]
    if proposta is None:
        resultado['sem_acao'] = {'justificativa': justificativa, 'chunks_recuperados': ids_chunks}
        return concluir()

    if sinais_parecer and not contexto_da_proposta_vigente(*consultar_checkins_atuais()):
        descartar_resposta_acao()
        return concluir()
    if dias_recorrencia_enviados is not None and consultar_recorrencia(para_acao=True) != dias_recorrencia_enviados:
        descartar_resposta_acao('contexto_monitor_alterado')
        return concluir()
    resultado['proposta'] = {'diagnostico_id': diagnostico_id, **proposta, 'chunks_recuperados': ids_chunks}
    avaliacao = _revisar_proposta(
        resultado_analise, proposta, chunks, perfis=perfis, agora=agora, revisar=revisar,
    )
    avaliacao['diagnostico_id'] = diagnostico_id
    resultado['avaliacao'] = avaliacao
    return concluir()
