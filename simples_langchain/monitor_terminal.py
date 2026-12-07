"""Controle local dos eventos do monitor e demonstração sintética de adesão."""

import argparse
from datetime import datetime, timedelta
import json
from pathlib import Path
from tempfile import TemporaryDirectory

from demo_integracao import MOCK, executar_fluxo
from historico_monitor import MENSAGEM_PAUSA_DEMO, ConfirmacaoSintetica, RegistroMonitor
from integracao_android import EntradaMonitor
from perfis_analista import ConsentimentosPerfil
from perfis_locais import BasePerfisLocal, CadastroPerfil, SilencioLocal, novo_id
from prototipo_analista import AgenteAnalista, Avaliacao, Sintese
from questionario_analista import exigir_perfil, sim_ou_nao
from uso_android import horario_utc


FUSO_DEMO = 'America/Sao_Paulo'
APP_DEMO = 'com.zhiliaoapp.musically'
MENSAGENS_ADESAO = {'cumpriu': 'cumpriu', 'nao_cumpriu': 'não cumpriu', 'nao_verificado': 'não verificado'}


def alerta_demo(usuario: str, instante: datetime) -> EntradaMonitor:
    dados = json.loads(MOCK.read_text(encoding='utf-8'))
    inicio = instante - timedelta(hours=2)
    dados['alerta_id'] = f'monitor-demo-{instante.strftime("%Y-%m-%d")}'
    dados['alerta'].update(
        usuario_id=usuario, horario_alerta=instante.isoformat(),
        periodo_uso={'inicio': inicio.isoformat(), 'fim': instante.isoformat()},
    )
    dados['relatorio_uso'].update(
        userId=usuario, collectedAt=horario_utc(instante),
        requestedPeriod={'start': horario_utc(inicio), 'end': horario_utc(instante)},
    )
    return EntradaMonitor.model_validate(dados)


def relatorio_demo(usuario: str, registro: RegistroMonitor, minutos_uso: int) -> dict:
    janela = registro.apresentacao
    assert janela is not None and registro.sugestao is not None
    inicio = horario_utc(janela.inicio)
    fim = horario_utc(janela.fim)
    return {
        'alerta_id': registro.alerta.alerta_id,
        'sugestao_id': registro.sugestao.id,
        'cobertura': {'inicio': inicio, 'fim': fim},
        'relatorio_uso': {
            'status': 'success', 'userId': usuario, 'source': 'SIMULATED', 'precision': 'simulated_exact_window',
            'requestedPeriod': {'start': inicio, 'end': fim}, 'collectedAt': fim,
            'apps': [{'packageName': APP_DEMO, 'appName': 'TikTok', 'foregroundTimeMs': minutos_uso * 60_000}],
        },
    }


def demonstrar() -> int:
    print('Demonstração sintética. O terminal simula o parecer e a proposta e não aciona ferramentas.')
    agora = datetime.fromisoformat('2026-10-28T18:00:00-03:00')

    def responder(_prompt, dados, esquema):
        if esquema is Sintese:
            parecer = 'sem_indicacao' if agora.day == 29 else 'merece_atencao'
            return Sintese(sintese=dados['frase_do_evento'], ids_ctbia=[], avaliacao_uso=parecer)
        return Avaliacao(
            pertinente=True, fundamentada=True, respeita_perfil=True,
            justificativa='Convite opcional ligado ao uso observado e à meta diária.',
        )

    consultas = []

    def propor(entrada):
        consultas.append(entrada)
        trecho = {'id': 'chunk-014', 'texto': 'Um lembrete opcional pode oferecer uma pausa quando a meta é atingida.'}
        proposta = {
            'metodo_acao': {
                'acao': 'Oferecer pausa opcional após atingir a meta diária.',
                'tool': 'enviar_notificacao',
                'parametros': {'mensagem': MENSAGEM_PAUSA_DEMO, 'aplicativo': APP_DEMO},
            },
            'justificativa': {'motivo': 'O trecho apoia o convite opcional.', 'evidencias': [trecho['id']]},
        }
        return proposta, [trecho], 'Proposta simulada.'

    with TemporaryDirectory(prefix='fluia-monitor-demo-') as pasta:
        base = BasePerfisLocal(Path(pasta) / 'perfis', agora=lambda: agora)
        usuario = novo_id()
        perfil = CadastroPerfil(
            usuario_id=usuario, aplicativos_meta=[APP_DEMO], limite_diario_minutos=40,
            consentimentos=ConsentimentosPerfil(analisar_uso_android=True, consultar_acao=True),
            silencio=SilencioLocal(
                dias_da_semana=list(range(1, 8)), inicio_local='22:00', fim_local='07:00', fuso=FUSO_DEMO,
            ),
        )
        base.gravar(perfil)
        # Opt-ins explícitos do perfil fictício, separado dos cadastros reais.
        base.consentir_monitor(usuario, 'historico', True)
        base.consentir_monitor(usuario, 'repasse', True)
        print('Perfil fictício criado. Histórico e repasse do monitor autorizados na demonstração.')
        for dia in (28, 29, 30):
            agora = datetime.fromisoformat(f'2026-10-{dia}T18:00:00-03:00')
            entrada = alerta_demo(usuario, agora)
            resultado = executar_fluxo(
                entrada, agora=lambda: agora, analista=AgenteAnalista(responder), propor=propor, perfis=base,
            )
            cadastro = exigir_perfil(base.ler(usuario))
            registro = cadastro.monitor.eventos[entrada.alerta_id]
            dias = resultado['monitor']['dias_confirmados']
            print(f'{dia}/10 · {dias} dia(s) de alerta confirmado · {registro.encaminhamento}')
            if registro.revisao == 'aceita':
                print(f'Proposta em revisão interna · {MENSAGENS_ADESAO[registro.adesao]}')
                if dia == 30:
                    trecho = consultas[-1]['diagnostico'].split('[RECORRÊNCIA OBSERVADA NO MONITOR]\n', 1)[1]
                    print(trecho.split('[/RECORRÊNCIA OBSERVADA NO MONITOR]', 1)[0].strip())
                main(['apresentar-pausa-demo', usuario, entrada.alerta_id], base=base)
                registro = exigir_perfil(base.ler(usuario)).monitor.eventos[entrada.alerta_id]
                agora = registro.apresentacao.fim
                arquivo = Path(pasta) / 'confirmacao-sintetica.json'
                arquivo.write_text(json.dumps(relatorio_demo(usuario, registro, 0 if dia == 28 else 1)),
                                   encoding='utf-8')
                main(['confirmar-adesao-demo', usuario, str(arquivo)], base=base)
            else:
                print(f'Sem proposta apresentada · {MENSAGENS_ADESAO[registro.adesao]}')

        agora = datetime.fromisoformat('2026-10-30T23:50:00-03:00')
        dados_silencio = alerta_demo(usuario, agora).model_dump(mode='json')
        dados_silencio['alerta_id'] += '-silencio'
        chamadas_antes = len(consultas)
        resultado = executar_fluxo(
            EntradaMonitor.model_validate(dados_silencio), agora=lambda: agora,
            analista=AgenteAnalista(responder), propor=propor, perfis=base,
        )
        assert len(consultas) == chamadas_antes
        assert dados_silencio['alerta_id'] in exigir_perfil(base.ler(usuario)).monitor.eventos
        print(f"30/10 à noite · evento registrado · {resultado['diagnostico']['encaminhamento']} · sem consulta à Ação")
    return 0


def main(argv: list[str] | None = None, *, base: BasePerfisLocal | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    comandos = parser.add_subparsers(dest='comando', required=True)
    comandos.add_parser('demo', help='Demonstra o fluxo com um perfil temporário e somente dados sintéticos.')
    for escopo in ('historico', 'repasse'):
        comando = comandos.add_parser(escopo)
        comando.add_argument('usuario_id')
        comando.add_argument('escolha', choices=('autorizar', 'revogar'))
    for nome in ('consultar', 'apagar'):
        comandos.add_parser(nome).add_argument('usuario_id')
    apresentar = comandos.add_parser('apresentar-pausa-demo')
    apresentar.add_argument('usuario_id')
    apresentar.add_argument('alerta_id')
    confirmar = comandos.add_parser('confirmar-adesao-demo')
    confirmar.add_argument('usuario_id')
    confirmar.add_argument('arquivo', type=Path)
    args = parser.parse_args(argv)

    if args.comando == 'demo':
        return demonstrar()
    base = base or BasePerfisLocal()
    try:
        if args.comando in {'historico', 'repasse'}:
            permitir = args.escolha == 'autorizar'
            cadastro = exigir_perfil(base.ler(args.usuario_id))
            ativo = cadastro.monitor.autorizado if args.comando == 'historico' else cadastro.monitor.repasse_autorizado
            if permitir and ativo:
                print('Autorização já ativa. Use revogar para desativar.')
            else:
                pergunta = (
                    'Autoriza guardar alertas e seus estados por até 30 dias neste perfil local?'
                    if args.comando == 'historico' else
                    'Autoriza enviar à Ação apenas a contagem de dias com alertas recorrentes do mesmo tipo e app?'
                )
                if not permitir or sim_ou_nao(pergunta):
                    exigir_perfil(base.consentir_monitor(args.usuario_id, args.comando, permitir))
                    print('Autorização registrada.' if permitir else 'Autorização revogada.')
        elif args.comando == 'consultar':
            monitor = exigir_perfil(base.ler(args.usuario_id)).monitor
            print(monitor.model_dump_json(indent=2, exclude={
                'revisao_historico': True, 'revisao_repasse': True,
                'eventos': {'__all__': {'alerta': {'impressao_evidencia'}}},
            }))
        elif args.comando == 'apagar':
            exigir_perfil(base.apagar_monitor(args.usuario_id))
            print('Eventos do monitor apagados deste perfil.')
        elif args.comando == 'apresentar-pausa-demo':
            base.apresentar_pausa_demo(
                args.usuario_id, args.alerta_id, lambda texto: print(f'Apresentação simulada · {texto}', flush=True),
            )
        else:
            with args.arquivo.open('rb') as arquivo:
                conteudo = arquivo.read(131_073)
            if len(conteudo) > 131_072:
                raise ValueError('O arquivo de confirmação sintética é muito grande.')
            confirmacao = ConfirmacaoSintetica.model_validate_json(conteudo)
            adesao = base.confirmar_adesao(args.usuario_id, confirmacao)
            print(f'Adesão · {MENSAGENS_ADESAO[adesao]}')
    except (OSError, ValueError) as erro:
        parser.error(str(erro))
    return 0


if __name__ == '__main__':
    raise SystemExit(main())
