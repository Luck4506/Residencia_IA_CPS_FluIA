from datetime import datetime
from types import SimpleNamespace
from unittest.mock import Mock

import pytest

import demo_integracao
from demo_integracao import CASOS_MENU, HORA_MOCK, MOCK, executar_fluxo
from integracao_android import EntradaMonitor, PeriodoSilencio
from ponte_acao import montar_proposta
from prototipo_analista import AgenteAnalista, Avaliacao, Sintese, ler_json


def proposta_tiktok(evidencia='CHUNK 14', app='TikTok'):
    return {
        'metodo_acao': {
            'acao': 'Enviar lembrete opcional após exceder a meta diária.',
            'tool': 'enviar_notificacao',
            'parametros': {'mensagem': 'Você passou de 40 minutos hoje. Que tal fazer uma pausa?', 'aplicativo': app},
        },
        'justificativa': {'motivo': 'O trecho apoia o lembrete opcional.', 'evidencias': [evidencia]},
    }


CHUNKS = [{'id': 'chunk-014', 'texto': 'Um lembrete opcional pode indicar a meta diária atingida.'}]


@pytest.fixture
def entrada():
    return ler_json(MOCK)


@pytest.fixture
def agente():
    def responder(prompt, dados, esquema):
        if esquema is Sintese:
            return Sintese(sintese=dados['frase_do_evento'], ids_ctbia=[], avaliacao_uso='merece_atencao')
        assert dados['evidencias_recuperadas'] == {'14': CHUNKS[0]['texto']}
        assert dados['perfil']['limitacoes'][0]['id'] == 'lim_01'
        assert dados['proposta_acao']['metodo_acao']['tool'] == 'enviar_notificacao'
        return Avaliacao(pertinente=True, fundamentada=True, respeita_perfil=True,
                         justificativa='A proposta respeita a meta e o horário de silêncio.')

    return AgenteAnalista(responder)


def rodar(entrada, agente, propor, *horarios):
    instantes = iter(map(datetime.fromisoformat, horarios))
    return executar_fluxo(EntradaMonitor.model_validate(entrada), agora=instantes.__next__,
                          analista=agente, propor=propor, perfis=demo_integracao.PERFIS_INTEGRACAO)


def test_encaminha_e_revisa_com_os_trechos_reais_desta_consulta(entrada, agente):
    propor = Mock(return_value=(proposta_tiktok(), CHUNKS, 'Lembrete adequado.'))
    resultado = rodar(entrada, agente, propor, HORA_MOCK, HORA_MOCK, HORA_MOCK)

    assert resultado['diagnostico']['encaminhamento'] == 'avaliar_proposta'
    assert resultado['avaliacao']['decisao'] == 'aceita'
    assert resultado['proposta']['diagnostico_id'] == resultado['avaliacao']['diagnostico_id']
    enviado, = propor.call_args.args
    texto = enviado['diagnostico']
    assert enviado['diagnostico_id'] == resultado['diagnostico_id']
    assert enviado['evento_detectado']['tempo_primeiro_plano_ms'] == 3_480_000
    assert enviado['evento_detectado']['limite_diario_minutos'] == 40
    assert enviado['evento_detectado']['avaliado_em'] == HORA_MOCK
    assert enviado['evento_detectado']['horario_de_silencio_ativo'] is False
    assert '58 min' in texto
    assert 'Quantidade de aberturas não informada' in texto
    assert any('13h às 18h' in regra for regra in enviado['restricoes'])


def test_recusa_citacao_ausente_da_recuperacao(entrada, agente):
    propor = Mock(return_value=(proposta_tiktok('CHUNK 02'), CHUNKS, 'Proposta com referência inválida.'))
    resultado = rodar(entrada, agente, propor, HORA_MOCK, HORA_MOCK)

    assert resultado['avaliacao']['decisao'] == 'recusada'
    assert resultado['avaliacao']['codigo'] == 'fundamentacao_insuficiente'


def test_recusa_notificacao_de_outro_aplicativo(entrada, agente):
    propor = Mock(return_value=(proposta_tiktok(app='Instagram'), CHUNKS, 'Aplicativo divergente.'))
    resultado = rodar(entrada, agente, propor, HORA_MOCK, HORA_MOCK)

    assert resultado['avaliacao']['codigo'] == 'aplicativo_incompativel'


@pytest.mark.parametrize('descricao', ['null', 'Recuperado CHUNK 01', 'Recuperado o chunk 03'])
def test_recusa_ferramenta_sem_descricao_da_acao(entrada, agente, descricao):
    proposta = proposta_tiktok()
    proposta['metodo_acao']['acao'] = descricao
    propor = Mock(return_value=(proposta, CHUNKS, 'Descrição ausente.'))
    resultado = rodar(entrada, agente, propor, HORA_MOCK, HORA_MOCK)

    assert resultado['avaliacao']['decisao'] == 'recusada'
    assert resultado['avaliacao']['codigo'] == 'sugestao_invalida'


@pytest.mark.parametrize('descricao', [
    'Configurar um limite de sessão de 40 minutos.',
    'Configurar um limite de duração de sessão definido pelo próprio usuário.',
])
def test_recusa_converter_limite_diario_em_limite_por_sessao(entrada, agente, descricao):
    proposta = proposta_tiktok()
    proposta['metodo_acao']['acao'] = descricao
    propor = Mock(return_value=(proposta, CHUNKS, 'Mudança indevida na meta.'))
    resultado = rodar(entrada, agente, propor, HORA_MOCK, HORA_MOCK)

    assert resultado['avaliacao']['codigo'] == 'escopo_da_meta_incompativel'


def test_recusa_uma_notificacao_que_promete_silenciar_avisos(entrada, agente):
    proposta = proposta_tiktok()
    proposta['metodo_acao']['acao'] = 'Desativação de notificações não essenciais'
    propor = Mock(return_value=(proposta, CHUNKS, 'A proposta promete silenciar notificações.'))

    resultado = rodar(entrada, agente, propor, HORA_MOCK, HORA_MOCK)

    assert resultado['avaliacao']['codigo'] == 'efeito_da_ferramenta_incompativel'


def test_registra_decisao_sem_acao(entrada, agente):
    propor = Mock(return_value=(None, CHUNKS, 'Nenhuma intervenção adequada.'))
    resultado = rodar(entrada, agente, propor, HORA_MOCK)

    assert resultado['sem_acao']['chunks_recuperados'] == ['chunk-014']
    assert 'avaliacao' not in resultado


@pytest.mark.parametrize('ferramenta', [None, 'null', ''])
def test_reconhece_saida_sem_ferramenta(ferramenta):
    assert montar_proposta(SimpleNamespace(ferramenta_solicitada=ferramenta)) is None


def test_expediente_confirma_diagnostico_e_interrompe_antes_da_acao(entrada, agente):
    propor = Mock()
    resultado = rodar(entrada, agente, propor, '2026-10-29T19:00:00Z')

    assert resultado['diagnostico']['status'] == 'confirmado'
    assert resultado['diagnostico']['encaminhamento'] == 'bloqueado_por_limitacao_do_usuario'
    assert resultado['diagnostico']['limitacao_id'] == 'lim_01'
    propor.assert_not_called()


def test_silencio_iniciado_entre_proposta_e_revisao(entrada, agente):
    propor = Mock(return_value=(proposta_tiktok(), CHUNKS, 'Lembrete adequado.'))
    resultado = rodar(entrada, agente, propor, '2026-10-30T12:59:00-03:00',
                      '2026-10-30T13:00:00-03:00')

    assert resultado['avaliacao']['decisao'] == 'recusada'
    assert resultado['avaliacao']['codigo'] == 'bloqueado_por_limitacao_do_usuario'
    propor.assert_called_once()


def test_silencio_iniciado_durante_a_revisao(entrada, agente):
    propor = Mock(return_value=(proposta_tiktok(), CHUNKS, 'Lembrete adequado.'))
    resultado = rodar(
        entrada, agente, propor, '2026-10-30T12:58:00-03:00',
        '2026-10-30T12:59:00-03:00', '2026-10-30T13:00:00-03:00',
    )

    assert resultado['avaliacao']['decisao'] == 'recusada'
    assert resultado['avaliacao']['codigo'] == 'bloqueado_por_limitacao_do_usuario'


@pytest.mark.parametrize(('instante', 'vigente'), [
    ('2026-10-30T21:59:59-03:00', False),
    ('2026-10-31T01:00:00Z', True),
    ('2026-10-31T06:59:59-03:00', True),
    ('2026-10-31T07:00:00-03:00', False),
    ('2026-11-01T02:00:00-03:00', False),
])
def test_silencio_que_cruza_meia_noite_usa_o_dia_de_inicio(instante, vigente):
    periodo = PeriodoSilencio(
        contexto='sono', dias_da_semana=[5],
        inicio_local='22:00', fim_local='07:00', fuso='America/Sao_Paulo',
    )
    assert periodo.vigente(datetime.fromisoformat(instante)) is vigente


@pytest.mark.parametrize(('tool', 'parametros', 'codigo'), [
    ('bloquear_aplicativo', {'periodo': 'dia_inteiro'}, 'consentimento_nao_comprovado'),
    ('configurar_lembrete_de_uso', {
        'limite_minutos': 40, 'opcional': False, 'mensagem': 'Meta atingida.',
    }, 'lembrete_obrigatorio'),
])
def test_recusa_restricao_sem_autorizacao(entrada, agente, tool, parametros, codigo):
    proposta = proposta_tiktok()
    proposta['metodo_acao'].update(
        tool=tool, parametros={'pacote': 'com.zhiliaoapp.musically', **parametros},
    )
    propor = Mock(return_value=(proposta, CHUNKS, 'Proposta para revisão.'))

    resultado = rodar(entrada, agente, propor, HORA_MOCK, HORA_MOCK)

    assert resultado['avaliacao']['codigo'] == codigo


@pytest.mark.parametrize('alteracao', [
    {'precision': 'android_aggregated_not_exact'},
    {'source': 'ANDROID_USAGE_STATS'},
    {'status': 'access_denied'},
    {'userId': 'outro-usuario'},
])
def test_evidencia_insuficiente_nao_chega_ao_agente_de_acao(entrada, agente, alteracao):
    entrada['relatorio_uso'].update(alteracao)
    propor = Mock()
    resultado = rodar(entrada, agente, propor, HORA_MOCK)

    assert resultado['diagnostico']['status'] == 'inconclusivo'
    assert resultado['diagnostico']['encaminhamento'] == 'encerrar_sem_proposta'
    propor.assert_not_called()


def test_relatorio_exato_rejeita_duracao_maior_que_a_janela(entrada):
    entrada['relatorio_uso']['apps'][0]['foregroundTimeMs'] = 7_200_001
    responder = Mock()
    propor = Mock()
    resultado = rodar(entrada, AgenteAnalista(responder), propor, HORA_MOCK)
    responder.assert_not_called()

    assert resultado['diagnostico']['status'] == 'inconclusivo'
    assert resultado['diagnostico']['avaliacao_uso'] == 'inconclusivo'
    assert 'Síntese:' not in resultado['diagnostico']['texto']
    assert resultado['diagnostico']['llm']['status'] == 'dispensado'
    assert resultado['diagnostico']['fontes_recuperadas'] == []
    assert resultado['diagnostico']['referencias_ctbia'] == []
    propor.assert_not_called()


def test_negacao_de_acesso_bloqueia_interrupcoes_mesmo_com_aberturas(agente):
    _, arquivo, horario = CASOS_MENU['3']
    entrada = ler_json(arquivo)
    entrada['relatorio_uso'] = {'status': 'access_denied'}
    propor = Mock()
    resultado = rodar(entrada, agente, propor, horario)

    assert resultado['diagnostico']['status'] == 'inconclusivo'
    propor.assert_not_called()


@pytest.mark.parametrize(('opcao', 'status', 'chama_acao'), [
    ('3', 'confirmado', True),
    ('4', 'sem_evidencia_de_prejuizo', False),
])
def test_mocks_alternativos_usam_perfis_e_relatorios_correspondentes(opcao, status, chama_acao, agente):
    _, arquivo, horario = CASOS_MENU[opcao]
    propor = Mock(return_value=(None, CHUNKS, 'Sem proposta.'))
    resultado = rodar(ler_json(arquivo), agente, propor, horario)

    assert resultado['diagnostico']['status'] == status
    assert resultado['uso_android']['status'] == 'disponivel'
    assert propor.called is chama_acao


def test_menu_troca_de_mock_e_volta_apos_erro(monkeypatch, tmp_path, capsys):
    arquivo_proprio = tmp_path / 'meu mock.json'
    respostas = iter(['8', '5', f'"{arquivo_proprio}"', '3', '2', '0'])
    monkeypatch.setattr('builtins.input', lambda _: next(respostas))
    executar = Mock(side_effect=[FileNotFoundError('Arquivo ausente'), 0, 0])
    monkeypatch.setattr(demo_integracao, 'executar_arquivo', executar)

    assert demo_integracao.executar_menu() == 0
    assert executar.call_args_list[0].args == (arquivo_proprio, None)
    assert executar.call_args_list[1].args[0].name == 'monitor_instagram.json'
    assert executar.call_args_list[2].args == (MOCK, datetime.fromisoformat('2026-10-29T16:00:00-03:00'))
    saida = capsys.readouterr().out
    assert 'Escolha uma das opções exibidas.' in saida
    assert 'Arquivo ausente' in saida
    assert saida.count('FluIA · escolha um cenário') == 5


def test_recusa_tempo_planejado_inventado_em_meta_de_estudo(agente):
    _, arquivo, horario = CASOS_MENU['3']
    proposta = proposta_tiktok(app='Instagram')
    proposta['metodo_acao']['acao'] = 'Oferecer uma pausa opcional.'
    proposta['metodo_acao']['parametros']['mensagem'] = 'Você excedeu o tempo planejado para o Instagram.'
    resultado = rodar(ler_json(arquivo), agente, Mock(return_value=(proposta, CHUNKS, '')), horario, horario)
    assert resultado['avaliacao']['codigo'] == 'escopo_da_meta_incompativel'


def test_trecho_recuperado_de_sessao_nao_fundamenta_meta_diaria(entrada, agente):
    chunks = [{
        'id': 'CHUNK 01',
        'texto': ('SITUAÇÃO: O tempo de utilização ultrapassa o limite de duração durante uma sessão ativa.\n'
                  'ESTRATÉGIA: Oferecer uma pausa opcional.'),
    }]
    propor = Mock(return_value=(proposta_tiktok('CHUNK 01'), chunks, ''))
    resultado = rodar(entrada, agente, propor, HORA_MOCK, HORA_MOCK)
    assert resultado['avaliacao']['decisao'] == 'recusada'
    assert resultado['avaliacao']['codigo'] == 'fundamentacao_insuficiente'
    assert resultado['avaliacao']['chunks_acao_citados'] == ['01']
