"""Serviços da variante local, com projeções específicas para a interface Android."""

from datetime import datetime, timezone
from zoneinfo import ZoneInfo

from pydantic import BaseModel, ConfigDict, Field

from agente_analista.integracao_android import HoraLocal, conferir_fuso
from agente_acao.integracao_analista import propor_com_rag
from agente_analista.agente import AgenteAnalista
from agente_analista.perfil.cadastro import CadastroPerfil, PacoteAndroid, PacotesAndroid, Minutos, SilencioLocal
from agente_analista.perfil.checkins import RespostasCheckin, resumir_checkins, resumo_exibivel
from agente_analista.perfil.questionario import ContextoQuestionario
from agente_analista.perfil.contrato import ConsentimentosPerfil
from agente_analista.fluxo import executar_fluxo
from agente_acao.orientacoes import revisar_orientacao

from .focus import PedidoFoco, TentativasFoco, TIPO_FOCO
from .monitor import PedidoMonitor, TIPO_MONITOR, TentativasMonitor
from .occurrence import PedidoAnalise, ocorrencia
from .signals import preparar_sinais


def agora_utc():
    return datetime.now(timezone.utc)


class DadosLocais(BaseModel):
    model_config = ConfigDict(strict=True, extra='forbid', hide_input_in_errors=True)


class Preferencias(DadosLocais):
    preservar_mensagens: bool
    manter_apps: bool
    reducao_gradual: bool
    questionario: ContextoQuestionario | None = None

    def campos(self) -> list[str]:
        return [
            chave for chave, ativa in (
                ('preservar_mensagens_importantes', self.preservar_mensagens),
                ('manter_apps_acessiveis', self.manter_apps),
                ('reducao_gradual', self.reducao_gradual),
            ) if ativa
        ]


class Configuracao(Preferencias):
    pacote: PacoteAndroid | None
    limite: Minutos | None
    estudo: bool
    silencio: SilencioLocal | None = None
    analisar: bool
    monitor_automatico: bool = False
    monitor_intervalo_min: int = Field(default=15, ge=5, le=60)
    acao: bool
    checkins: bool
    personalizar: bool
    repassar_checkins: bool
    historico: bool
    historico_medicoes: bool = False
    horario_habitual_dormir: HoraLocal | None = None
    aplicativos_estudo_declarados: PacotesAndroid = Field(default_factory=list)
    aplicativos_de_trabalho: PacotesAndroid = Field(default_factory=list)
    repassar_historico: bool
    pielot: bool
    sobrecarga: bool


class Checkin(DadosLocais):
    fuso: str
    respostas: RespostasCheckin


def configurar(base, usuario: str, dados: Configuracao) -> None:
    if (
        (dados.limite is not None or dados.estudo) and dados.pacote is None
        or (dados.acao or dados.monitor_automatico) and not dados.analisar
        or (dados.pielot or dados.sobrecarga) and not dados.analisar
        or dados.personalizar and not dados.checkins
        or dados.repassar_checkins and not (dados.personalizar and dados.acao)
        or dados.historico_medicoes and not dados.historico
        or dados.repassar_historico and not (dados.historico and dados.acao)
    ):
        raise ValueError('Configuração ou consentimentos incompatíveis.')

    cadastro = CadastroPerfil(
        usuario_id=usuario, preferencias=dados.campos(), silencio=dados.silencio,
        questionario=dados.questionario if dados.analisar and dados.questionario else ContextoQuestionario(),
        monitor_intervalo_min=dados.monitor_intervalo_min,
        horario_habitual_dormir=dados.horario_habitual_dormir,
        aplicativos_estudo_declarados=dados.aplicativos_estudo_declarados,
        aplicativos_de_trabalho=dados.aplicativos_de_trabalho,
        aplicativos_meta=[dados.pacote] if dados.limite is not None else [],
        limite_diario_minutos=dados.limite, reduzir_interrupcoes_estudo=dados.estudo,
        aplicativos_estudo=[dados.pacote] if dados.estudo else [],
        consentimentos=ConsentimentosPerfil(
            analisar_uso_android=dados.analisar, consultar_acao=dados.acao,
            monitorar_uso_android=dados.monitor_automatico,
            prever_pielot=dados.pielot, estimar_sobrecarga=dados.sobrecarga,
        ),
    )

    def atualizar_consentimentos(atual: CadastroPerfil) -> None:
        atual.consentimento_checkins = dados.checkins
        if not dados.checkins:
            atual.checkins.clear()
        atual.definir_personalizacao(dados.personalizar)
        atual.definir_repasse(dados.repassar_checkins)
        atual.monitor.definir_historico(dados.historico)
        atual.monitor.definir_medicoes(dados.historico_medicoes)
        atual.monitor.definir_repasse(dados.repassar_historico)

    base.gravar(cadastro, atualizar_consentimentos=atualizar_consentimentos)


def estado(base, usuario: str, fuso: str, *, incluir_cenarios: bool = False) -> dict:
    conferir_fuso(fuso)
    cadastro = base.ler(usuario)
    if cadastro is None:
        return {'cadastrado': False}
    padrao = resumir_checkins(cadastro.checkins, datetime.now(ZoneInfo(fuso))) if cadastro.consentimento_checkins else {}
    itens = sorted(cadastro.monitor.eventos.values(), key=lambda item: item.alerta.ocorrido_em, reverse=True)
    return {
        'cadastrado': True,
        'configuracao': {
            'questionario': cadastro.questionario.model_dump(),
            'preservar_mensagens': 'preservar_mensagens_importantes' in cadastro.preferencias,
            'manter_apps': 'manter_apps_acessiveis' in cadastro.preferencias,
            'reducao_gradual': 'reducao_gradual' in cadastro.preferencias,
            'pacote': next(iter(cadastro.aplicativos_estudo or cadastro.aplicativos_meta), None),
            'limite': cadastro.limite_diario_minutos,
            'estudo': cadastro.reduzir_interrupcoes_estudo,
            'silencio': cadastro.silencio.model_dump(mode='json') if cadastro.silencio else None,
            'analisar': cadastro.consentimentos.analisar_uso_android,
            'monitor_automatico': cadastro.consentimentos.monitorar_uso_android,
            'monitor_intervalo_min': cadastro.monitor_intervalo_min,
            'acao': cadastro.consentimentos.consultar_acao,
            'checkins': cadastro.consentimento_checkins,
            'personalizar': cadastro.personalizacao_checkins,
            'repassar_checkins': cadastro.repasse_checkins,
            'historico': cadastro.monitor.autorizado,
            'historico_medicoes': cadastro.monitor.medicoes_autorizadas,
            'horario_habitual_dormir': cadastro.horario_habitual_dormir,
            'aplicativos_estudo_declarados': cadastro.aplicativos_estudo_declarados,
            'aplicativos_de_trabalho': cadastro.aplicativos_de_trabalho,
            'repassar_historico': cadastro.monitor.repasse_autorizado,
            'pielot': cadastro.consentimentos.prever_pielot,
            'sobrecarga': cadastro.consentimentos.estimar_sobrecarga,
        },
        'checkins': [item.model_dump(mode='json') for item in cadastro.checkins],
        'padrao': resumo_exibivel(padrao, incluir_orientacao=False) if padrao else {},
        'medicoes': [
            {'dia': dia.dia, 'janelas': dia.janelas,
             'minutos_estimados': sum(app.primeiro_plano_ms for app in dia.apps.values()) / 60_000}
            for dia in sorted(cadastro.monitor.medicoes.values(), key=lambda item: item.ultimo_fim, reverse=True)[:7]
        ],
        'historico': projetar_historico(itens),
        **({'historico_cenarios': projetar_historico(sorted(
            cadastro.monitor.cenarios.eventos.values(), key=lambda item: item.alerta.ocorrido_em, reverse=True,
        ))} if incluir_cenarios else {}),
    }


def projetar_historico(itens) -> list[dict]:
    return [
        {
            'data': item.alerta.ocorrido_em.isoformat(),
            'tipo': item.alerta.tipo,
            'revisao': item.revisao,
            'parecer': item.parecer,
            'estado_proposta': item.estado_proposta,
            'execucao': item.execucao,
            'encaminhamento': item.encaminhamento,
            'confirmado': item.confirmado,
            'adesao': item.adesao,
        } for item in itens
    ]


def analisar(
    base, usuario: str, pedido: PedidoAnalise, *,
    analista: AgenteAnalista, propor=propor_com_rag, simulado: bool = False,
) -> dict:
    perfil = base.ler(usuario)
    if perfil is None or not perfil.consentimentos.analisar_uso_android:
        raise PermissionError('O perfil precisa autorizar a análise de uso.')
    agora = lambda: datetime.now(timezone.utc)
    entrada = ocorrencia(pedido, perfil, agora(), simulado=simulado)
    return concluir_analise(base, entrada, agora, analista, propor, simulado=simulado)


def analisar_monitor(
    base, usuario: str, pedido: PedidoMonitor, *, tentativas: TentativasMonitor,
    analista: AgenteAnalista, propor=propor_com_rag, simulado: bool = False,
    teste_monitor: bool = False, dados_redes_teste: dict | None = None,
    agora=agora_utc, cenario: bool = False,
) -> dict:
    perfil = base.ler(usuario)
    if perfil is None or not (
        perfil.consentimentos.analisar_uso_android and perfil.consentimentos.monitorar_uso_android
    ):
        raise PermissionError('O perfil precisa autorizar monitor e análise.')
    instante = agora()
    entrada = pedido.para_ocorrencia(
        usuario, instante, minutos=perfil.monitor_intervalo_min, teste=teste_monitor, simulado=simulado,
    )
    motivo = None
    if perfil.silencio and perfil.silencio.vigente(instante):
        motivo = 'bloqueado_por_limitacao_do_usuario'
    elif not tentativas.reservar(usuario, entrada, instante) or not base.registrar_medicao(usuario, entrada):
        motivo = 'alerta_ja_registrado'

    if motivo:
        return {
            'protocol_version': 3, 'requestId': pedido.requestId, 'status': 'no_suggestion',
            'reason_code': motivo, 'suggestions': [], 'simulado': simulado, 'teste_monitor': teste_monitor,
            **({'silencio_no_relogio_teste': motivo == 'bloqueado_por_limitacao_do_usuario'} if cenario else {}),
        }

    dados_teste = dados_redes_teste if teste_monitor else None
    entrada.dados_redes = preparar_sinais(
        perfil, entrada, pedido.pielot_android, dados_teste=dados_teste, exigir_personalizacao=cenario,
    )
    resposta = concluir_analise(base, entrada, agora, analista, propor, simulado=simulado, cenario=cenario)
    return {**resposta, 'teste_monitor': teste_monitor, 'redes_simuladas': dados_teste is not None}


def analisar_foco(
    base, usuario: str, pedido: PedidoFoco, *, tentativas: TentativasFoco,
    analista: AgenteAnalista, propor=propor_com_rag, teste_monitor: bool = False,
    simulado: bool = False, dados_redes_teste: dict | None = None,
    agora=agora_utc, cenario: bool = False, cenario_encerrado: bool = False,
) -> dict:
    perfil = base.ler(usuario)
    if perfil is None or not perfil.consentimentos.analisar_uso_android:
        raise PermissionError('O perfil precisa autorizar análise de uso.')
    instante = agora()
    entrada = pedido.para_ocorrencia(usuario, instante, simulado=simulado, cenario_encerrado=cenario_encerrado)
    motivo = None
    if perfil.silencio and perfil.silencio.vigente(instante):
        motivo = 'bloqueado_por_limitacao_do_usuario'
    elif pedido.fora_do_foco_ms <= pedido.limite_min * 60_000:
        motivo = 'session_without_excess'
    elif not tentativas.reservar(usuario, pedido, instante):
        motivo = 'alerta_ja_registrado'
    if motivo:
        return {
            'protocol_version': 3, 'requestId': pedido.requestId, 'status': 'no_suggestion',
            'reason_code': motivo, 'suggestions': [], 'simulado': simulado, 'teste_monitor': teste_monitor,
            **({'silencio_no_relogio_teste': motivo == 'bloqueado_por_limitacao_do_usuario'} if cenario else {}),
        }

    dados_teste = dados_redes_teste if teste_monitor else None
    entrada.dados_redes = preparar_sinais(
        perfil, entrada, pedido.pielot_android, dados_teste=dados_teste, exigir_personalizacao=cenario,
    )
    resposta = concluir_analise(base, entrada, agora, analista, propor, simulado=simulado, cenario=cenario)
    return {**resposta, 'teste_monitor': teste_monitor, 'redes_simuladas': dados_teste is not None}


def concluir_analise(base, entrada, agora, analista, propor, *, simulado: bool, cenario: bool = False) -> dict:
    evento = entrada.alerta.evento_aplicativo
    tipo = evento.tipo if evento else entrada.alerta.script_origem
    automatica = tipo in {TIPO_MONITOR, TIPO_FOCO}
    chamadas = {}

    def consultar_acao(diagnostico):
        chamadas['acao'] = True
        proposta, trechos, motivo = propor(diagnostico)
        chamadas['trechos_acao'] = len(trechos)
        return proposta, trechos, motivo

    def revisar(analise, proposta, trechos):
        chamadas['revisor'] = True
        return revisar_orientacao(analista, analise, proposta, trechos)

    resultado = executar_fluxo(
        entrada, agora=agora, analista=analista, propor=consultar_acao if cenario else propor, perfis=base,
        exigir_busca_hibrida=automatica, registrar_contexto=cenario,
        revisar=revisar,
    )
    if resultado.get('status') == 'rejeitado':
        raise ValueError('Ocorrência incompatível com o histórico.')

    diagnostico = resultado['diagnostico']
    revisao = resultado.get('avaliacao', {})
    proposta = resultado.get('proposta', {}).get('orientacao')
    sugestoes = []
    if revisao.get('decisao') == 'aceita' and proposta is not None:
        sugestoes.append({
            'id': entrada.alerta_id,
            'title': {
                TIPO_FOCO: 'Orientação durante o foco', TIPO_MONITOR: 'Orientação para sua rotina',
            }.get(tipo, 'Orientação para sua meta'),
            'body': proposta['texto'],
            'motivo': (
                'Orientação revisada para a observação e as preferências autorizadas.'
                if automatica else 'Orientação revisada para a meta declarada e a ocorrência observada.'
            ),
            'refs': [proposta['referencia']], 'chunkIds': [proposta['referencia']],
            'origin': 'android_local', 'kind': tipo,
        })

    motivo = diagnostico['encaminhamento']
    uso = resultado['uso_android']['status']
    if resultado.get('erro_acao') or motivo in {'falha_na_sintese', 'falha_historico_monitor'} or (
        revisao.get('codigo') in {'revisao_indisponivel', 'revisao_invalida'}
    ):
        estado_analise = 'error'
    elif sugestoes:
        estado_analise = 'ok'
        motivo = 'aprovada'
    else:
        estado_analise = 'no_suggestion'
        if revisao.get('decisao') == 'recusada':
            motivo = 'recusada'
        elif resultado.get('sem_acao'):
            motivo = 'acao_sem_proposta'
        elif uso != 'disponivel' and tipo != TIPO_FOCO:
            motivo = uso
        elif motivo == 'encerrar_sem_proposta' and tipo == 'limite_diario_app':
            motivo = 'agregado_inconclusivo'

    detalhes = {}
    if cenario:
        campos_sinais = ('status', 'modelo', 'data_prevista', 'previsao_minutos', 'classe_heuristica', 'motivo')
        detalhes['diagnostico_teste'] = {
            'analista': diagnostico['status'],
            'sintese_ollama': diagnostico['llm']['status'],
            'sintese_validada': diagnostico.get('sintese_validada'),
            'motivo_encaminhamento': diagnostico.get('motivo_encaminhamento'),
            'avaliacao_uso': diagnostico['avaliacao_uso'],
            'trechos_analista': len(diagnostico['fontes_recuperadas']),
            'contexto_sintese': diagnostico.get('contexto_sintese'),
            'dias_historico_enviados_sintese': diagnostico.get('dias_historico_enviados_sintese', 0),
            'acao': chamadas.get('acao', False),
            'trechos_acao': chamadas.get('trechos_acao'),
            'revisor': chamadas.get('revisor', False),
            'revisao': revisao.get('decisao'),
            'codigo_revisao': revisao.get('codigo'),
            'modelos': {
                nome: {campo: sinal[campo] for campo in campos_sinais if campo in sinal}
                for nome, sinal in diagnostico['previsoes'].items()
            },
        }

    return {
        **detalhes,
        'protocol_version': 3, 'requestId': entrada.alerta_id, 'status': estado_analise,
        'reason_code': motivo, 'suggestions': sugestoes, 'simulado': simulado,
        'sinais': {nome: sinal['status'] for nome, sinal in diagnostico['previsoes'].items()},
        'busca_analista': diagnostico['estrategia_busca'],
    }
