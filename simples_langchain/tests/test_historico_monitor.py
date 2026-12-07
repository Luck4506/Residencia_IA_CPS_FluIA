from datetime import datetime, timedelta
import json
from unittest.mock import Mock

import pytest

import prototipo_analista
from demo_integracao import executar_fluxo
from historico_monitor import MENSAGEM_PAUSA_DEMO, ConfirmacaoSintetica
from integracao_android import EntradaMonitor
from monitor_terminal import APP_DEMO, FUSO_DEMO, alerta_demo, main, relatorio_demo
from perfis_analista import ConsentimentosPerfil
from perfis_locais import BasePerfisLocal, CadastroPerfil, SilencioLocal, novo_id
from ponte_acao import RAIZ_ACAO
from prototipo_analista import AgenteAnalista, Avaliacao, Sintese


HORA = datetime.fromisoformat('2026-10-28T18:00:00-03:00')
CHUNK = {'id': 'chunk-014', 'texto': 'Um lembrete opcional permite oferecer uma pausa após a meta diária.'}
MARCADOR_MONITOR = '[RECORRÊNCIA OBSERVADA NO MONITOR]'


@pytest.fixture
def perfil_local(tmp_path):
    base = BasePerfisLocal(tmp_path / 'perfis', agora=lambda: HORA)
    usuario = novo_id()
    cadastro = CadastroPerfil(
        usuario_id=usuario, aplicativos_meta=[APP_DEMO], limite_diario_minutos=40,
        consentimentos=ConsentimentosPerfil(analisar_uso_android=True, consultar_acao=True),
    )
    base.gravar(cadastro)
    return base, usuario


def agente(parecer='merece_atencao'):
    def responder(_prompt, dados, esquema):
        if esquema is Sintese:
            return Sintese(sintese=dados['frase_do_evento'], ids_ctbia=[], avaliacao_uso=parecer)
        return Avaliacao(pertinente=True, fundamentada=True, respeita_perfil=True, justificativa='Pausa opcional.')

    return AgenteAnalista(responder)


def proposta_opcional(mensagem=MENSAGEM_PAUSA_DEMO):
    return {
        'metodo_acao': {
            'acao': 'Oferecer uma pausa opcional neste aplicativo.', 'tool': 'enviar_notificacao',
            'parametros': {'mensagem': mensagem, 'aplicativo': APP_DEMO},
        },
        'justificativa': {'motivo': 'O trecho apoia a pausa.', 'evidencias': [CHUNK['id']]},
    }, [CHUNK], 'Proposta sintética.'


def rodar(base, usuario, *, entrada=None, parecer='merece_atencao', propor=None):
    if propor is None:
        propor = Mock(return_value=proposta_opcional())
    entrada = entrada or alerta_demo(usuario, base.agora())
    return executar_fluxo(entrada, agora=base.agora, analista=agente(parecer), propor=propor, perfis=base)


def test_demo_de_terminal_mostra_recorrencia_e_tres_estados(capsys):
    assert main(['demo']) == 0
    texto = capsys.readouterr().out
    assert '28/10 · 1 dia(s)' in texto
    assert '29/10 · 2 dia(s) de alerta confirmado · parecer_sem_indicacao_para_acao' in texto
    assert '30/10 · 3 dia(s)' in texto
    assert '3 dias distintos na janela de 7 dias' in texto
    assert 'Adesão · cumpriu' in texto
    assert 'Adesão · não cumpriu' in texto
    assert 'Sem proposta apresentada · não verificado' in texto
    assert '30/10 à noite · evento registrado · bloqueado_por_limitacao_do_usuario · sem consulta à Ação' in texto


def test_opt_in_independente_idempotencia_e_isolamento(perfil_local, monkeypatch, capsys):
    base, usuario = perfil_local
    outro = novo_id()
    base.gravar(CadastroPerfil(usuario_id=outro))
    propor = Mock(return_value=proposta_opcional())
    entrada = alerta_demo(usuario, HORA)
    assert rodar(base, usuario, entrada=entrada, propor=propor).get('monitor') is None
    assert base.ler(usuario).monitor.eventos == {}

    monkeypatch.setattr('builtins.input', lambda _: '')
    assert main(['historico', usuario, 'autorizar'], base=base) == 0
    assert not base.ler(usuario).monitor.autorizado
    monkeypatch.setattr('builtins.input', lambda _: 'sim')
    with pytest.raises(SystemExit):
        main(['repasse', usuario, 'autorizar'], base=base)
    assert main(['historico', usuario, 'autorizar'], base=base) == 0
    assert not base.ler(usuario).consentimento_checkins
    primeira = rodar(base, usuario, entrada=entrada, propor=propor)
    segunda = rodar(base, usuario, entrada=entrada, propor=propor)
    assert primeira['monitor']['status'] == 'registrado'
    assert segunda['monitor']['status'] == 'duplicado'
    assert segunda['diagnostico']['encaminhamento'] == 'alerta_ja_registrado'
    assert propor.call_count == 2  # Uma consulta anterior ao opt-in e outra para o registro novo.
    assert list(base.ler(usuario).monitor.eventos) == [entrada.alerta_id]
    assert base.ler(outro).monitor.eventos == {}

    capsys.readouterr()
    assert main(['consultar', usuario], base=base) == 0
    registro = json.loads(capsys.readouterr().out)['eventos'][entrada.alerta_id]
    assert registro['sugestao']['ferramenta'] == 'enviar_notificacao'
    assert registro['revisao'] == 'aceita'
    assert registro['execucao'] is None
    assert registro['apresentacao'] is None
    assert registro['adesao'] == 'nao_verificado'

    assert main(['apagar', usuario], base=base) == 0
    assert base.ler(usuario).monitor.autorizado
    assert base.ler(usuario).monitor.eventos == {}


@pytest.mark.parametrize('situacao', ['sem_indicacao', 'silencio', 'inconclusivo', 'sem_medicao_do_app'])
def test_consulta_base_tecnica_e_guarda_evento_sem_disparar_acao(perfil_local, monkeypatch, situacao):
    base, usuario = perfil_local
    base.consentir_monitor(usuario, 'historico', True)
    cadastro = base.ler(usuario)
    if situacao == 'silencio':
        cadastro.silencio = SilencioLocal(
            dias_da_semana=[3], inicio_local='18:00', fim_local='20:00', fuso=FUSO_DEMO,
        )
        base.gravar(cadastro, exigir_existente=True)

    dados = alerta_demo(usuario, HORA).model_dump(mode='json')
    if situacao == 'inconclusivo':
        dados['relatorio_uso']['apps'] = []
    if situacao == 'sem_medicao_do_app':
        dados['relatorio_uso']['apps'] = [
            {'packageName': 'com.exemplo.valido', 'appName': 'Outro app', 'foregroundTimeMs': 10},
            {'packageName': 'com.exemplo.invalido', 'appName': 'App inválido', 'foregroundTimeMs': -1},
        ]
    entrada = EntradaMonitor.model_validate(dados)
    buscar = Mock(wraps=prototipo_analista.contexto_cientifico)
    monkeypatch.setattr(prototipo_analista, 'contexto_cientifico', buscar)
    propor = Mock()
    resultado = rodar(
        base, usuario, entrada=entrada, propor=propor,
        parecer='sem_indicacao' if situacao == 'sem_indicacao' else 'merece_atencao',
    )
    buscar.assert_called_once()
    assert buscar.call_args.args[0]['tipo'] == 'limite_diario_app'
    registro = base.ler(usuario).monitor.eventos[entrada.alerta_id]
    assert registro.encaminhamento == {
        'sem_indicacao': 'parecer_sem_indicacao_para_acao',
        'silencio': 'bloqueado_por_limitacao_do_usuario',
        'inconclusivo': 'encerrar_sem_proposta',
        'sem_medicao_do_app': 'encerrar_sem_proposta',
    }[situacao]
    assert registro.sugestao is registro.revisao is registro.execucao is None
    assert registro.adesao == 'nao_verificado'
    propor.assert_not_called()
    if situacao in {'inconclusivo', 'sem_medicao_do_app'}:
        assert not registro.confirmado
        assert resultado['diagnostico']['llm']['status'] == 'dispensado'
        assert resultado['diagnostico']['fontes_recuperadas']
        assert resultado['diagnostico']['referencias_ctbia'] == []


def test_rag_sem_trechos_permanece_sem_citacoes(perfil_local, monkeypatch):
    base, usuario = perfil_local
    base.consentir_monitor(usuario, 'historico', True)
    monkeypatch.setattr(prototipo_analista, 'contexto_cientifico', Mock(return_value={
        'status': 'sem_trechos', 'trechos': [],
    }))
    propor = Mock()
    resultado = rodar(base, usuario, parecer='sem_indicacao', propor=propor)
    assert resultado['diagnostico']['evidencia_cientifica'] == 'sem_trechos'
    assert resultado['diagnostico']['referencias_ctbia'] == resultado['diagnostico']['fontes_recuperadas'] == []
    assert len(base.ler(usuario).monitor.eventos) == 1
    propor.assert_not_called()


def test_evidencia_invalida_e_id_conflitante_nao_gravam(perfil_local):
    base, usuario = perfil_local
    base.consentir_monitor(usuario, 'historico', True)
    original = alerta_demo(usuario, HORA)
    dados = original.model_dump(mode='json')
    dados['relatorio_uso']['userId'] = novo_id()
    propor = Mock()
    rodar(base, usuario, entrada=EntradaMonitor.model_validate(dados), propor=propor)
    assert base.ler(usuario).monitor.eventos == {}
    propor.assert_not_called()

    rodar(base, usuario, entrada=original, parecer='sem_indicacao')
    dados = alerta_demo(usuario, HORA + timedelta(hours=1)).model_dump(mode='json')
    base.agora = lambda: HORA + timedelta(hours=1)
    resultado = rodar(base, usuario, entrada=EntradaMonitor.model_validate(dados), propor=propor)
    assert resultado['status'] == 'rejeitado'
    assert resultado['erros'][0]['codigo'] == 'alerta_monitor_incompativel'
    registro, = base.ler(usuario).monitor.eventos.values()
    assert registro.alerta.ocorrido_em == HORA
    propor.assert_not_called()


@pytest.mark.parametrize('autorizar_repasse', [False, True])
def test_tres_dias_confirmados_lidos_do_perfil_em_novas_chamadas(perfil_local, autorizar_repasse, monkeypatch):
    monkeypatch.syspath_prepend(str(RAIZ_ACAO))
    from agente.modelos import DiagnosticoEntrada
    from agente.prompts import montar_prompt_decisao

    base, usuario = perfil_local
    base.consentir_monitor(usuario, 'historico', True)
    if autorizar_repasse:
        base.consentir_monitor(usuario, 'repasse', True)

    for delta in range(3):
        base = BasePerfisLocal(base.diretorio, agora=lambda: HORA + timedelta(days=delta))
        propor = Mock(return_value=proposta_opcional())
        resposta = rodar(base, usuario, propor=propor)
        assert resposta['monitor']['dias_confirmados'] == delta + 1
        payload, = propor.call_args.args
        texto = payload['diagnostico']
        deve_repassar = delta == 2 and autorizar_repasse
        assert (MARCADOR_MONITOR in texto) == deve_repassar
        prompt = montar_prompt_decisao(DiagnosticoEntrada.from_dict(payload), CHUNK['texto'], [])
        assert (MARCADOR_MONITOR in prompt) == deve_repassar
        assert '[CONTEXTO LONGITUDINAL AUTORIZADO]' not in texto
        if MARCADOR_MONITOR in texto:
            agregado = texto.split(MARCADOR_MONITOR, 1)[1]
            assert '3 dias distintos' in agregado and '7 dias' in agregado
            assert '2026-' not in agregado
            assert usuario not in agregado and 'sugestao' not in agregado and 'adesao' not in agregado


@pytest.mark.parametrize(('minutos', 'estado'), [(0, 'cumpriu'), (1, 'nao_cumpriu')])
def test_confirma_janela_simulada_de_sugestao_apresentada(perfil_local, tmp_path, minutos, estado):
    base, usuario = perfil_local
    base.consentir_monitor(usuario, 'historico', True)
    entrada = alerta_demo(usuario, HORA)
    rodar(base, usuario, entrada=entrada)
    assert main(['apresentar-pausa-demo', usuario, entrada.alerta_id], base=base) == 0
    registro = base.ler(usuario).monitor.eventos[entrada.alerta_id]
    assert registro.apresentacao.inicio == HORA
    base.agora = lambda: HORA + timedelta(minutes=12)
    arquivo = tmp_path / 'confirmacao.json'
    dados = relatorio_demo(usuario, registro, minutos)
    arquivo.write_text(json.dumps(dados))
    assert main(['confirmar-adesao-demo', usuario, str(arquivo)], base=base) == 0
    verificado = base.ler(usuario).monitor.eventos[entrada.alerta_id]
    assert verificado.execucao is None and verificado.revisao == 'aceita'
    assert verificado.adesao == estado
    assert verificado.verificada_em == base.agora()

    # Uma nova tentativa com os mesmos IDs não reescreve o resultado.
    arquivo.write_text(json.dumps(relatorio_demo(usuario, registro, 0 if minutos else 1)))
    assert main(['confirmar-adesao-demo', usuario, str(arquivo)], base=base) == 0
    assert base.ler(usuario).monitor.eventos[entrada.alerta_id].adesao == estado


@pytest.mark.parametrize('ausencia', [
    'sem_cobertura', 'cobertura_curta', 'janela_errada', 'usuario_errado', 'app_errado',
    'coleta_precoce', 'coleta_futura', 'sugestao_errada', 'fonte_real', 'sem_apresentacao', 'app_sem_registro',
])
def test_evidencia_insuficiente_mantem_nao_verificado(perfil_local, ausencia):
    base, usuario = perfil_local
    base.consentir_monitor(usuario, 'historico', True)
    entrada = alerta_demo(usuario, HORA)
    rodar(base, usuario, entrada=entrada)
    registro = base.ler(usuario).monitor.eventos[entrada.alerta_id]
    meio = (HORA + timedelta(minutes=5)).isoformat()
    fim = (HORA + timedelta(minutes=10)).isoformat()

    if ausencia == 'sem_apresentacao':
        confirmacao = {
            'alerta_id': entrada.alerta_id, 'sugestao_id': registro.sugestao.id,
            'cobertura': {'inicio': HORA.isoformat(), 'fim': fim},
            'relatorio_uso': {'source': 'SIMULATED', 'userId': usuario},
        }
    else:
        base.apresentar_pausa_demo(usuario, entrada.alerta_id, Mock())
        registro = base.ler(usuario).monitor.eventos[entrada.alerta_id]
        confirmacao = relatorio_demo(usuario, registro, 0)
        bruto = confirmacao['relatorio_uso']
        if ausencia == 'sem_cobertura':
            confirmacao.pop('cobertura')
        elif ausencia == 'cobertura_curta':
            confirmacao['cobertura']['inicio'] = meio
        elif ausencia == 'janela_errada':
            bruto['requestedPeriod']['start'] = meio
        elif ausencia == 'usuario_errado':
            bruto['userId'] = novo_id()
        elif ausencia == 'app_errado':
            bruto['apps'][0]['packageName'] = 'com.exemplo.outro'
        elif ausencia == 'coleta_precoce':
            bruto['collectedAt'] = meio
        elif ausencia == 'coleta_futura':
            bruto['collectedAt'] = (HORA + timedelta(minutes=13)).isoformat()
        elif ausencia == 'sugestao_errada':
            confirmacao['sugestao_id'] = 'sugestao-divergente'
        elif ausencia == 'fonte_real':
            bruto['source'] = 'ANDROID_USAGE_STATS'
        elif ausencia == 'app_sem_registro':
            bruto['apps'] = []

    base.agora = lambda: HORA + timedelta(minutes=12)
    estado = base.confirmar_adesao(usuario, ConfirmacaoSintetica.model_validate(confirmacao))
    assert estado == 'nao_verificado'
    salvo = base.ler(usuario).monitor.eventos[entrada.alerta_id]
    assert salvo.adesao == 'nao_verificado' and salvo.verificada_em is None


def test_proposta_sem_janela_e_silencio_impedem_apresentacao(perfil_local):
    base, usuario = perfil_local
    base.consentir_monitor(usuario, 'historico', True)
    primeira = alerta_demo(usuario, HORA)
    rodar(base, usuario, entrada=primeira, propor=Mock(return_value=proposta_opcional('Que tal fazer uma pausa?')))
    with pytest.raises(ValueError, match='sugestão de pausa simulada'):
        base.apresentar_pausa_demo(usuario, primeira.alerta_id, Mock())

    base.agora = lambda: HORA + timedelta(days=1)
    segunda = alerta_demo(usuario, base.agora())
    rodar(base, usuario, entrada=segunda)
    cadastro = base.ler(usuario)
    cadastro.silencio = SilencioLocal(
        dias_da_semana=list(range(1, 8)), inicio_local='22:00', fim_local='07:00', fuso=FUSO_DEMO,
    )
    base.gravar(cadastro, exigir_existente=True)
    base.agora = lambda: HORA + timedelta(days=1, hours=4)
    apresentar = Mock()
    with pytest.raises(ValueError, match='horário de silêncio'):
        base.apresentar_pausa_demo(usuario, segunda.alerta_id, apresentar)
    apresentar.assert_not_called()
    for registro in base.ler(usuario).monitor.eventos.values():
        assert registro.apresentacao is None and registro.adesao == 'nao_verificado'


def test_retencao_e_revogacao_removem_historico_privado(perfil_local):
    base, usuario = perfil_local
    base.consentir_monitor(usuario, 'historico', True)
    base.consentir_monitor(usuario, 'repasse', True)
    entrada = alerta_demo(usuario, HORA)
    rodar(base, usuario, entrada=entrada, parecer='sem_indicacao')
    arquivo = base.diretorio / f'{usuario}.json'
    assert entrada.alerta_id in arquivo.read_text()

    base.agora = lambda: HORA + timedelta(days=30)
    assert base.ler(usuario).monitor.eventos == {}
    assert entrada.alerta_id not in arquivo.read_text()

    recente = alerta_demo(usuario, base.agora())
    rodar(base, usuario, entrada=recente, parecer='sem_indicacao')
    assert recente.alerta_id in arquivo.read_text()
    base.consentir_monitor(usuario, 'historico', False)
    monitor = base.ler(usuario).monitor
    assert not monitor.autorizado and not monitor.repasse_autorizado and monitor.eventos == {}
    assert recente.alerta_id not in arquivo.read_text()


def test_revogar_repasse_em_transito_mantem_alerta_e_descarta_proposta(perfil_local):
    base, usuario = perfil_local
    base.consentir_monitor(usuario, 'historico', True)
    base.consentir_monitor(usuario, 'repasse', True)
    for delta in (0, 1):
        base.agora = lambda: HORA + timedelta(days=delta)
        rodar(base, usuario, parecer='sem_indicacao')

    def propor(entrada):
        assert MARCADOR_MONITOR in entrada['diagnostico']
        base.consentir_monitor(usuario, 'repasse', False)
        base.consentir_monitor(usuario, 'repasse', True)
        return proposta_opcional()

    base.agora = lambda: HORA + timedelta(days=2)
    resultado = rodar(base, usuario, propor=propor)
    assert resultado['diagnostico']['encaminhamento'] == 'contexto_monitor_alterado'
    assert 'proposta' not in resultado
    salvo = base.ler(usuario).monitor.eventos[resultado['alerta_id']]
    assert salvo.confirmado and salvo.sugestao is None and salvo.revisao is None
    assert salvo.encaminhamento == 'contexto_monitor_alterado'


def test_mesmo_id_com_outra_medicao_e_rejeitado(perfil_local):
    base, usuario = perfil_local
    base.consentir_monitor(usuario, 'historico', True)
    entrada = alerta_demo(usuario, HORA)
    rodar(base, usuario, entrada=entrada, parecer='sem_indicacao')
    arquivo = base.diretorio / f'{usuario}.json'
    antes = arquivo.read_bytes()
    divergente = entrada.model_dump(mode='json')
    divergente['relatorio_uso']['apps'][0]['foregroundTimeMs'] = 20 * 60_000
    propor = Mock()
    resultado = rodar(base, usuario, entrada=EntradaMonitor.model_validate(divergente), propor=propor)
    assert resultado['status'] == 'rejeitado'
    assert resultado['erros'][0]['codigo'] == 'alerta_monitor_incompativel'
    assert arquivo.read_bytes() == antes
    propor.assert_not_called()


def test_janela_comeca_depois_da_exibicao_da_pausa(perfil_local):
    base, usuario = perfil_local
    base.consentir_monitor(usuario, 'historico', True)
    entrada = alerta_demo(usuario, HORA)
    rodar(base, usuario, entrada=entrada)

    def exibir(_texto):
        base.agora = lambda: HORA + timedelta(seconds=20)

    registro = base.apresentar_pausa_demo(usuario, entrada.alerta_id, exibir)
    assert registro.apresentacao.inicio == HORA + timedelta(seconds=20)
    assert registro.apresentacao.fim == HORA + timedelta(minutes=10, seconds=20)


def test_sem_opt_in_preserva_ids_aceitos_pelo_contrato_do_monitor(perfil_local):
    base, usuario = perfil_local
    dados = alerta_demo(usuario, HORA).model_dump(mode='json')
    dados['alerta_id'] = 'alerta-' * 70
    propor = Mock(return_value=proposta_opcional())
    resultado = rodar(base, usuario, entrada=EntradaMonitor.model_validate(dados), propor=propor)
    assert resultado['diagnostico']['encaminhamento'] == 'avaliar_proposta'
    assert base.ler(usuario).monitor.eventos == {}
    propor.assert_called_once()


def test_relatorio_parcial_com_conflito_nao_gera_historico(perfil_local):
    base, usuario = perfil_local
    base.consentir_monitor(usuario, 'historico', True)
    dados = alerta_demo(usuario, HORA).model_dump(mode='json')
    dados['relatorio_uso']['apps'] += [
        {'packageName': APP_DEMO, 'appName': 'TikTok', 'foregroundTimeMs': 10},
        {'packageName': 'com.exemplo.outro', 'appName': 'Outro', 'foregroundTimeMs': 10},
    ]
    propor = Mock()
    resultado = rodar(base, usuario, entrada=EntradaMonitor.model_validate(dados), propor=propor)
    assert resultado['uso_android']['status'] == 'parcial'
    assert resultado['diagnostico']['status'] == 'inconclusivo'
    assert not base.ler(usuario).monitor.eventos
    propor.assert_not_called()


@pytest.mark.parametrize('escopo', ['historico', 'repasse'])
def test_revogacao_entre_revisao_e_gravacao_descarta_proposta(perfil_local, monkeypatch, escopo):
    base, usuario = perfil_local
    base.consentir_monitor(usuario, 'historico', True)
    base.consentir_monitor(usuario, 'repasse', True)
    for delta in (0, 1):
        base.agora = lambda: HORA + timedelta(days=delta)
        rodar(base, usuario, parecer='sem_indicacao')

    finalizar = base.finalizar_alerta

    def revogar_antes_de_gravar(*args, **kwargs):
        base.consentir_monitor(usuario, escopo, False)
        return finalizar(*args, **kwargs)

    monkeypatch.setattr(base, 'finalizar_alerta', revogar_antes_de_gravar)
    base.agora = lambda: HORA + timedelta(days=2)
    resultado = rodar(base, usuario)
    assert resultado['diagnostico']['encaminhamento'] == 'contexto_monitor_alterado'
    assert 'proposta' not in resultado and 'avaliacao' not in resultado
    monitor = base.ler(usuario).monitor
    if escopo == 'historico':
        assert monitor.eventos == {}
    else:
        salvo = monitor.eventos[resultado['alerta_id']]
        assert salvo.confirmado and salvo.sugestao is None and salvo.revisao is None
        assert salvo.encaminhamento == 'contexto_monitor_alterado'
