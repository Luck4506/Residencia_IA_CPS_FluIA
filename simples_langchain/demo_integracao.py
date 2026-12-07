"""Fluxo do monitor Android, do Agente Analista e do Agente de Ação no terminal."""

import argparse
from collections.abc import Callable
from contextlib import redirect_stdout
from datetime import datetime, timezone
from hashlib import sha256
import json
from os.path import expanduser
from pathlib import Path
import sys
from zoneinfo import ZoneInfo

from pydantic import TypeAdapter

from checkins_analista import formatar_resumo_checkins, horario_no_fuso, resumo_exibivel, sinais_para_parecer
from contexto_analista import consultar_perfil
from contratos_analista import Horario
from historico_monitor import AlertaObservado, RodadaMonitor
from integracao_android import EntradaMonitor, PerfilIntegracao, analisar_entrada, limitacao_vigente
from perfis_analista import BasePerfisMock, ConsultaPerfis, consentimento_ativo
from perfis_locais import BasePerfisLocal
from ponte_acao import montar_entrada_acao, propor_com_rag
from prototipo_analista import AgenteAnalista, DADOS
from uso_android import janela_android


PERFIS_INTEGRACAO = BasePerfisMock(DADOS / 'perfis_integracao.json', PerfilIntegracao)
MOCK = DADOS / 'monitor_tiktok.json'
HORA_MOCK = '2026-10-29T18:05:00-03:00'
CASOS_MENU = {
    '1': ('TikTok · fora do expediente', MOCK, HORA_MOCK),
    '2': ('TikTok · horário de silêncio', MOCK, '2026-10-29T16:00:00-03:00'),
    '3': ('Instagram · durante o estudo', DADOS / 'monitor_instagram.json', '2026-10-29T15:05:00-03:00'),
    '4': ('WhatsApp · uso profissional', DADOS / 'monitor_whatsapp.json', '2026-10-29T10:05:00-03:00'),
    '6': ('TikTok · RAG e duas redes (dados simulados)', DADOS / 'monitor_redes_demo.json', HORA_MOCK),
    '7': ('TikTok · duas redes em horário de silêncio', DADOS / 'monitor_redes_demo.json', '2026-10-29T16:00:00-03:00'),
}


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
        tipo=evento.tipo if evento else None, pacote=evento.pacote if evento else None,
        origem=uso.get('origem'), impressao_evidencia=impressao,
    )
    return base.registrar_alerta(
        entrada.alerta.usuario_id, alerta, confirmado=resultado_analise['diagnostico']['status'] == 'confirmado',
    )


def executar_fluxo(
    entrada: EntradaMonitor,
    *,
    agora: Callable[[], datetime],
    analista: AgenteAnalista,
    propor: Callable[[dict], tuple[dict | None, list[dict], str]] = propor_com_rag,
    perfis: ConsultaPerfis | None = None,
) -> dict:
    if perfis is None:
        # Somente os pontos de entrada de demonstração escolhem a base fictícia.
        perfis = BasePerfisLocal()
    resultado_analise = analisar_entrada(entrada, perfis)
    if resultado_analise['status'] == 'rejeitado':
        return resultado_analise

    analise = resultado_analise['analise']
    uso = analise['contexto']['uso_android']
    consulta_perfil = analise['contexto']['perfil']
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

    def concluir() -> dict:
        # O consentimento pode mudar durante a síntese, a proposta ou sua revisão.
        atual, resumo = consultar_checkins_atuais()
        diagnostico.pop('checkins', None)
        parecer_revogado = bool(sinais_parecer) and not personalizacao_vigente(resumo, sinais_parecer)
        if resumo:
            diagnostico['checkins'] = resumo_exibivel(resumo, incluir_orientacao=not parecer_revogado)
        if parecer_revogado:
            diagnostico.update(
                texto=diagnostico_base['texto'], avaliacao_uso='inconclusivo',
                llm={'status': 'dispensado'}, referencias_ctbia=[],
            )
        if consulta_iniciada and not contexto_da_proposta_vigente(atual, resumo):
            descartar_resposta_acao()
        if consulta_iniciada and dias_recorrencia_enviados is not None:
            if consultar_recorrencia(para_acao=True) != dias_recorrencia_enviados:
                descartar_resposta_acao('contexto_monitor_alterado')
        if base_local is not None and rodada_monitor is not None:
            if rodada_monitor.novo:
                try:
                    compativel = base_local.finalizar_alerta(
                        usuario, rodada_monitor, resultado,
                        dias_repassados=dias_recorrencia_enviados if consulta_iniciada else None,
                    )
                except (ValueError, OSError):
                    if consulta_iniciada and dias_recorrencia_enviados is not None:
                        descartar_resposta_acao('contexto_monitor_alterado')
                    resultado['monitor'] = {'status': 'falha_registro_decisao'}
                    return resultado
                if not compativel:
                    descartar_resposta_acao('contexto_monitor_alterado')
            dias = consultar_recorrencia()
            if dias is not None:
                resultado['monitor'] = {
                    'status': 'registrado' if rodada_monitor.novo else 'duplicado',
                    'dias_confirmados': dias,
                    'adesao': rodada_monitor.registro.adesao,
                }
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

    # Só consulta a Ação quando o diagnóstico confirma o caso e o perfil permite.
    if diagnostico['status'] != 'confirmado':
        diagnostico['encaminhamento'] = 'encerrar_sem_proposta'
        return concluir()
    if bloqueio:
        diagnostico['encaminhamento'] = bloqueio['codigo']
        diagnostico['motivo_encaminhamento'] = bloqueio['justificativa']
        if 'limitacao_id' in bloqueio:
            diagnostico['limitacao_id'] = bloqueio['limitacao_id']
        return concluir()
    if diagnostico['llm']['status'] != 'ok':
        diagnostico['encaminhamento'] = 'falha_na_sintese'
        return concluir()

    # A rede nunca decide o encaminhamento: o parecer contextual é da LLM.
    if diagnostico['avaliacao_uso'] != 'merece_atencao':
        diagnostico['encaminhamento'] = 'parecer_sem_indicacao_para_acao'
        return concluir()

    if not consentimento_ativo(consulta_perfil, 'consultar_acao'):
        diagnostico.update(
            encaminhamento='bloqueado_por_consentimento',
            motivo_encaminhamento='O perfil não autoriza consulta à Ação.',
        )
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
    dias_recorrencia_enviados = consultar_recorrencia(para_acao=True)
    if sinais_enviados or dias_recorrencia_enviados is not None:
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
    texto_acao = diagnostico_base['texto'] if sinais_parecer else diagnostico['texto']
    entrada_acao = montar_entrada_acao(
        analise, diagnostico_id, texto_acao, avaliado_em=hora_local.isoformat(),
        sinais_checkins=sinais_enviados, dias_recorrencia_monitor=dias_recorrencia_enviados,
    )
    diagnostico['encaminhamento'] = 'avaliar_proposta'
    consulta_iniciada = True
    try:
        proposta, chunks, justificativa = propor(entrada_acao)
    except Exception as erro:
        resultado['erro_acao'] = f'{type(erro).__name__}: {erro}'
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
    # O horário de silêncio pode ter começado enquanto a Ação montava a proposta.
    _, bloqueio = bloqueio_atual(analise, perfis, agora)
    if not bloqueio:
        resultado['avaliacao'] = analista.avaliar_analise(resultado_analise, proposta, chunks_acao=chunks)
        if resultado['avaliacao']['decisao'] == 'aceita':
            _, bloqueio = bloqueio_atual(analise, perfis, agora)
    if bloqueio:
        resultado['avaliacao'] = {'decisao': 'recusada', **bloqueio}
    resultado['avaliacao']['diagnostico_id'] = diagnostico_id
    return concluir()


def exibir(resultado: dict) -> None:
    diagnostico = resultado['diagnostico']
    print(f"\n[1/3] Analista · {resultado['diagnostico_id']}")
    print(diagnostico['texto'])
    if 'checkins' in diagnostico:
        print(f"\n{formatar_resumo_checkins(diagnostico['checkins'])}")
    print(f"Parecer sobre o uso: {diagnostico['avaliacao_uso'].replace('_', ' ')}")
    fontes = diagnostico.get('fontes_recuperadas', [])
    if fontes:
        print('\nBase científica do Analista')
        for fonte in fontes:
            if fonte.get('origem') == 'sintese_bibliografica':
                origem = f"síntese bibliográfica · publ. pp. {fonte['paginas_publicacao']}"
            else:
                origem = f"p. {fonte['pagina']} do PDF"
            print(f"  {fonte['fonte']} · {origem} · DOI {fonte['doi']}")
    elif diagnostico['evidencia_cientifica'] == 'base_indisponivel':
        print('\nBase científica do Analista indisponível nesta consulta.')
    citadas = ', '.join(fonte['id'] for fonte in diagnostico['referencias_ctbia'])
    if citadas:
        print(f'Fontes citadas no parecer: {citadas}')
    for rede, previsao in diagnostico.get('previsoes', {}).items():
        if 'previsao_minutos' in previsao:
            print(f"Previsão ({rede}): {previsao['previsao_minutos']} min para {previsao['data_prevista']}")
        elif 'classe_heuristica' in previsao:
            print(f"Classe experimental ({rede}): {previsao['classe_heuristica']}. {previsao['limite']}")
        else:
            print(f"Previsão ({rede}): {previsao['motivo']}")
    print(f"\nEncaminhamento · {diagnostico['encaminhamento']}")
    if diagnostico['llm']['status'] == 'erro':
        print(diagnostico['llm']['mensagem'])
    if 'motivo_encaminhamento' in diagnostico:
        print(diagnostico['motivo_encaminhamento'])
    if 'erro_acao' in resultado:
        print(f"\n[2/3] Ação · {resultado['erro_acao']}")
    if 'sem_acao' in resultado:
        print('\n[2/3] Ação · sem proposta de intervenção')
        print(resultado['sem_acao']['justificativa'])
    if 'proposta' in resultado:
        proposta = resultado['proposta']
        print(f"\n[2/3] Ação · trechos recuperados {', '.join(proposta['chunks_recuperados'])}")
        print(json.dumps(proposta['metodo_acao'], ensure_ascii=False, indent=2))
        print(proposta['justificativa']['motivo'])
        avaliacao = resultado['avaliacao']
        print(f"\n[3/3] Analista · proposta {avaliacao['decisao']}")
        print(avaliacao['justificativa'])


def executar_arquivo(
    caminho: Path, instante_mock: datetime | None, *, emitir_json: bool = False,
) -> int:
    entrada = EntradaMonitor.model_validate_json(caminho.read_text(encoding='utf-8'))
    usar_mock = instante_mock is not None
    if usar_mock and entrada.relatorio_uso.get('source') != 'SIMULATED':
        raise ValueError('A demonstração com perfis fictícios exige um relatório SIMULATED.')
    perfis = PERFIS_INTEGRACAO if usar_mock else BasePerfisLocal()

    def agora() -> datetime:
        return instante_mock or datetime.now(timezone.utc)

    with redirect_stdout(sys.stderr):
        resultado = executar_fluxo(entrada, agora=agora, analista=AgenteAnalista(), perfis=perfis)
    if emitir_json or resultado.get('status') == 'rejeitado':
        print(json.dumps(resultado, ensure_ascii=False, indent=2))
    else:
        exibir(resultado)
    return int(
        resultado.get('status') == 'rejeitado'
        or resultado['perfil']['status'] != 'disponivel'
        or 'erro_acao' in resultado
        or resultado['diagnostico']['llm']['status'] == 'erro'
        or resultado.get('avaliacao', {}).get('codigo') == 'ollama_indisponivel'
    )


def executar_menu() -> int:
    while True:
        print('\nFluIA · escolha um cenário')
        for numero, (nome, _, _) in CASOS_MENU.items():
            print(f'  {numero}  {nome}')
        print('  5  Abrir JSON do monitor com perfil local\n  0  Sair')
        try:
            opcao = input('Opção: ').strip()
            if opcao == '0':
                return 0
            if opcao == '5':
                arquivo = input('Caminho do JSON: ').strip().strip('\'"').strip()
                if not arquivo:
                    print('Informe o caminho de um arquivo JSON.')
                    continue
                caminho, instante = Path(expanduser(arquivo)), None
            elif opcao in CASOS_MENU:
                _, caminho, horario = CASOS_MENU[opcao]
                instante = datetime.fromisoformat(horario)
            else:
                print('Escolha uma das opções exibidas.')
                continue
        except (EOFError, KeyboardInterrupt):
            print()
            return 0

        print(f'\nJSON selecionado · {caminho}')
        try:
            executar_arquivo(caminho, instante)
        except (OSError, ValueError) as erro:
            print(f'Não foi possível processar o JSON.\n{erro}')
        except KeyboardInterrupt:
            print('\nExecução interrompida.')


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    entrada = parser.add_mutually_exclusive_group()
    entrada.add_argument('--entrada', type=Path, help='JSON do monitor. Consulta apenas o cadastro local.')
    entrada.add_argument('--entrada-simulada', type=Path, help='JSON de teste com os perfis fictícios do menu.')
    entrada.add_argument('--menu', action='store_true', help='Escolhe e repete casos no mesmo terminal.')
    parser.add_argument('--em', help='Horário ISO 8601 com fuso para demonstrações com perfis fictícios.')
    parser.add_argument('--json', action='store_true', help='Imprime as etapas em um objeto JSON.')
    args = parser.parse_args()
    if args.menu:
        if args.em or args.json:
            parser.error('--menu não pode ser combinado com --em ou --json.')
        return executar_menu()
    if args.entrada and args.em:
        parser.error('--em só está disponível para demonstrações com perfis fictícios.')
    try:
        instante = None if args.entrada else TypeAdapter(Horario).validate_python(args.em or HORA_MOCK)
        return executar_arquivo(args.entrada or args.entrada_simulada or MOCK, instante, emitir_json=args.json)
    except (OSError, ValueError) as erro:
        parser.error(str(erro))


if __name__ == '__main__':
    raise SystemExit(main())
