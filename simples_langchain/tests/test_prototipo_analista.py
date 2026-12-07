import json
from types import SimpleNamespace

import pytest
from pydantic import ValidationError

import analista_ollama
import prototipo_analista
from analista import receber_alerta
from analista_ollama import FalhaOllama, responder_ollama
from contrato_acao import PropostaAcao
from prototipo_analista import DADOS, AgenteAnalista, Avaliacao, Sintese, ler_json


@pytest.fixture
def mocks():
    return {
        'casos': ler_json(DADOS / 'exemplos_diagnostico.json'),
        'sugestoes': ler_json(DADOS / 'sugestoes_acao_mock.json'),
    }


def test_diagnostico_preserva_fatos_e_usa_perfil_e_contexto_ctbia(mocks):
    alerta = mocks['casos']['tiktok']['alerta']
    base = receber_alerta(alerta)['diagnostico']
    sintese = 'Na pesquisa, parte do uso migrou para mensagens instantâneas.'

    def responder(prompt, dados, esquema):
        assert dados['diagnostico'] == base
        assert dados['perfil']['metas'][0]['limite_diario_minutos'] == 40
        assert dados['ctbia']['simulado'] is False
        assert dados['ctbia']['trechos'][0]['doi'] == '10.1891/0889-8391.25.4.304'
        trecho = next(t for t in dados['ctbia']['trechos'] if t['doi'] == '10.1371/journal.pone.0272416')
        return esquema(sintese=sintese, ids_ctbia=[trecho['id']], avaliacao_uso='merece_atencao')

    diagnostico = AgenteAnalista(responder).criar_diagnostico(alerta)['diagnostico']

    assert diagnostico['status'] == 'confirmado'
    assert diagnostico['texto'].replace(f'Síntese: {sintese}\n\n', '') == base['texto']
    citacao = diagnostico['referencias_ctbia'][0]
    assert citacao['doi'] == '10.1371/journal.pone.0272416'
    assert citacao['url'].startswith('https://journals.plos.org/')
    fonte = next(f for f in diagnostico['fontes_recuperadas'] if f['id'] == citacao['id'])
    assert fonte['origem'] == 'trecho_pdf'
    assert citacao['pagina'] == fonte['pagina']


@pytest.mark.parametrize('respeita_perfil', [True, False])
def test_avalia_metodo_parametros_e_justificativa_da_acao(mocks, respeita_perfil):
    alerta = mocks['casos']['tiktok']['alerta']
    sugestao = mocks['sugestoes']['tiktok']['proposta']
    justificativa = 'A compatibilidade depende de preservar as preferências registradas.'

    def responder(prompt, dados, esquema):
        assert esquema is Avaliacao
        assert dados['proposta_acao'] == sugestao
        assert dados['proposta_acao']['metodo_acao']['parametros']['mensagem']
        assert dados['perfil']['preferencias']
        assert dados['ctbia']['trechos'][0]['doi'] == '10.1891/0889-8391.25.4.304'
        return esquema(pertinente=True, fundamentada=respeita_perfil,
                       respeita_perfil=respeita_perfil, justificativa=justificativa)

    volta = AgenteAnalista(responder).avaliar_sugestao(alerta, sugestao)

    assert volta['decisao'] == ('aceita' if respeita_perfil else 'recusada')
    assert volta['justificativa'] == justificativa
    assert volta['criterios']['respeita_perfil'] is respeita_perfil


def test_lembrete_requer_texto_para_exibir(mocks):
    proposta = mocks['sugestoes']['tiktok']['proposta']
    del proposta['metodo_acao']['parametros']['mensagem']

    with pytest.raises(ValidationError, match='parametros.mensagem'):
        PropostaAcao.model_validate(proposta)


def test_proposta_da_agenda_aceita_evento_completo():
    exemplo = ler_json(DADOS / 'proposta_google_agenda_mock.json')
    proposta = PropostaAcao.model_validate(exemplo)
    parametros = proposta.metodo_acao.parametros

    assert parametros.titulo == 'Estudo sem redes sociais'
    assert (parametros.fim - parametros.inicio).total_seconds() == 1800


@pytest.mark.parametrize(('campo', 'valor'), [
    ('titulo', ''),
    ('inicio', '2026-11-30T19:30:00'),
    ('fim', '2026-11-30T19:00:00-03:00'),
])
def test_proposta_da_agenda_recusa_dados_invalidos(campo, valor):
    exemplo = ler_json(DADOS / 'proposta_google_agenda_mock.json')
    exemplo['metodo_acao']['parametros'][campo] = valor

    with pytest.raises(ValidationError, match=f'parametros.{campo}'):
        PropostaAcao.model_validate(exemplo)


def nao_deve_chamar_llm(*args):
    pytest.fail('As verificações iniciais deveriam resolver o caso.')


def test_recusa_intervencao_profissional_se_o_alerta_nao_indica_prejuizo(mocks):
    alerta = mocks['casos']['whatsapp']['alerta']
    sugestao = mocks['sugestoes']['whatsapp']['proposta']

    volta = AgenteAnalista(nao_deve_chamar_llm).avaliar_sugestao(alerta, sugestao)

    assert volta['decisao'] == 'recusada'
    assert volta['codigo'] == 'diagnostico_sem_indicacao'
    assert volta['diagnostico_status'] == 'sem_evidencia_de_prejuizo'


def test_nao_considera_o_id_antigo_de_notificacoes_como_fundamentacao_atual(mocks):
    alerta = mocks['casos']['instagram']['alerta']
    sugestao = mocks['sugestoes']['instagram']['proposta']
    sugestao['metodo_acao']['parametros']['preservar_mensagens_importantes'] = True
    sugestao['justificativa']['evidencias'] = ['08']

    volta = AgenteAnalista(nao_deve_chamar_llm).avaliar_sugestao(alerta, sugestao)

    assert volta['decisao'] == 'recusada'
    assert volta['codigo'] == 'fundamentacao_insuficiente'


def test_recusa_silenciar_mensagens_importantes_antes_de_consultar_o_modelo(mocks):
    alerta = mocks['casos']['instagram']['alerta']
    sugestao = mocks['sugestoes']['instagram']['proposta']

    volta = AgenteAnalista(nao_deve_chamar_llm).avaliar_sugestao(alerta, sugestao)

    assert volta['decisao'] == 'recusada'
    assert volta['codigo'] == 'mensagens_importantes_desprotegidas'


@pytest.mark.parametrize('campo', ['tool', 'parametros', 'justificativa'])
def test_recusa_tool_desconhecida_parametros_invalidos_ou_justificativa_ausente(mocks, campo):
    alerta = mocks['casos']['tiktok']['alerta']
    proposta = mocks['sugestoes']['tiktok']['proposta']
    if campo == 'tool':
        proposta['metodo_acao']['tool'] = 'tool_desconhecida'
    elif campo == 'parametros':
        proposta['metodo_acao']['parametros']['limite_minutos'] = '40'
    else:
        del proposta['justificativa']

    volta = AgenteAnalista(nao_deve_chamar_llm).avaliar_sugestao(alerta, proposta)

    assert volta['decisao'] == 'recusada'
    assert volta['codigo'] == 'sugestao_invalida'
    assert volta['erros']


def test_recusa_tool_direcionada_ao_aplicativo_errado(mocks):
    alerta = mocks['casos']['tiktok']['alerta']
    proposta = mocks['sugestoes']['tiktok']['proposta']
    proposta['metodo_acao']['parametros']['pacote'] = 'com.whatsapp'

    volta = AgenteAnalista(nao_deve_chamar_llm).avaliar_sugestao(alerta, proposta)

    assert volta['decisao'] == 'recusada'
    assert volta['codigo'] == 'aplicativo_incompativel'


def test_continua_aceitando_markdown_da_implementacao_anterior(mocks):
    sugestao = '## Estratégia recomendada\nOferecer um lembrete.\n## Plano de ação\nAvisar aos 40 min.\n## Fundamentação\nO CHUNK 02 permite avisos.'

    def responder(prompt, dados, esquema):
        assert dados['sugestao_markdown'] == sugestao
        return esquema(pertinente=True, fundamentada=True, respeita_perfil=True, justificativa='Respeita a meta.')

    resultado = AgenteAnalista(responder).avaliar_sugestao(mocks['casos']['tiktok']['alerta'], sugestao_markdown=sugestao)

    assert resultado['decisao'] == 'aceita'
    assert resultado['chunks_acao_citados'] == ['02']


def test_alerta_invalido_nao_chega_a_llm():
    agente = AgenteAnalista(nao_deve_chamar_llm)

    assert agente.criar_diagnostico({})['status'] == 'rejeitado'
    assert agente.avaliar_sugestao({}, 'texto')['codigo'] == 'alerta_invalido'


def test_llm_indisponivel_mantem_diagnostico_base_e_nao_aprova(mocks):
    def responder(*args):
        raise FalhaOllama('Serviço indisponível.')

    agente = AgenteAnalista(responder)
    alerta = mocks['casos']['tiktok']['alerta']
    sugestao = mocks['sugestoes']['tiktok']['proposta']
    diagnostico = agente.criar_diagnostico(alerta)['diagnostico']

    assert diagnostico['llm']['status'] == 'erro'
    assert diagnostico['texto'] == receber_alerta(alerta)['diagnostico']['texto']
    assert agente.avaliar_sugestao(alerta, sugestao)['codigo'] == 'ollama_indisponivel'


@pytest.mark.parametrize('resposta_valida', [True, False])
def test_cliente_ollama_envia_esquema_e_valida_json(monkeypatch, resposta_valida):
    class ClienteMock:
        def __init__(self, **kwargs):
            assert kwargs['host'] == 'http://127.0.0.1:11434'

        def __enter__(self):
            return self

        def __exit__(self, *args):
            pass

        def show(self, modelo):
            return SimpleNamespace(modelfile='FROM /pesos/sha256-' + 'a' * 64)

        def chat(self, **kwargs):
            assert kwargs['model'] == 'modelo-teste'
            assert kwargs['format'] == Sintese.model_json_schema()
            assert kwargs['stream'] is False
            conteudo = {'sintese': 'Síntese de teste.', 'ids_ctbia': [], 'avaliacao_uso': 'inconclusivo'} if resposta_valida else {'sintese': 12}
            return SimpleNamespace(message=SimpleNamespace(content=json.dumps(conteudo)))

    monkeypatch.setenv('OLLAMA_MODEL', 'modelo-teste')
    monkeypatch.setattr(analista_ollama, 'Client', ClienteMock)

    if resposta_valida:
        assert responder_ollama('prompt', {}, Sintese).sintese == 'Síntese de teste.'
    else:
        with pytest.raises(FalhaOllama, match='formato esperado'):
            responder_ollama('prompt', {}, Sintese)


def test_demo_entrega_os_tres_casos_em_json(monkeypatch, capsys, mocks):
    def responder(prompt, dados, esquema):
        if esquema is Sintese:
            return Sintese(sintese='Síntese de teste.', ids_ctbia=[], avaliacao_uso='merece_atencao')
        respeita_perfil = any(
            trecho['doi'] == '10.1371/journal.pone.0272416'
            for trecho in dados['ctbia']['trechos']
        )
        return Avaliacao(pertinente=True, fundamentada=respeita_perfil,
                         respeita_perfil=respeita_perfil, justificativa='Revisão de teste.')

    monkeypatch.setattr(prototipo_analista, 'AgenteAnalista', lambda: AgenteAnalista(responder))
    monkeypatch.setattr('sys.argv', ['prototipo_analista', 'demo'])

    assert prototipo_analista.main() == 0
    saida = json.loads(capsys.readouterr().out)
    assert [item['caso'] for item in saida] == list(mocks['casos'])
    assert all(item['confere_com_mock'] for item in saida)
    assert all(item['sugestao_acao']['metodo_acao'] for item in saida)


def test_avaliar_le_proposta_json_de_arquivo(monkeypatch, capsys, tmp_path, mocks):
    proposta = mocks['sugestoes']['tiktok']['proposta']
    arquivo = tmp_path / 'proposta.json'
    arquivo.write_text(json.dumps(proposta, ensure_ascii=False), encoding='utf-8')

    def responder(prompt, dados, esquema):
        assert dados['proposta_acao'] == proposta
        return esquema(pertinente=True, fundamentada=True, respeita_perfil=True, justificativa='Respeita a meta.')

    monkeypatch.setattr(prototipo_analista, 'AgenteAnalista', lambda: AgenteAnalista(responder))
    monkeypatch.setattr('sys.argv', ['prototipo_analista', 'avaliar', '--caso', 'tiktok', '--sugestao', str(arquivo)])

    assert prototipo_analista.main() == 0
    assert json.loads(capsys.readouterr().out)['decisao'] == 'aceita'


def test_modelo_remoto_e_recusado_antes_de_enviar_dados(monkeypatch):
    from unittest.mock import MagicMock

    cliente = MagicMock()
    cliente.show.return_value = SimpleNamespace(modelfile='FROM modelo-remoto:cloud')
    cliente.__enter__.return_value = cliente
    monkeypatch.setattr(analista_ollama, 'Client', lambda **kwargs: cliente)
    with pytest.raises(FalhaOllama, match='pesos instalados'):
        responder_ollama('prompt', {}, Sintese)
    cliente.chat.assert_not_called()


def test_revisao_integrada_sem_recuperacao_nao_consulta_tabela_mock(mocks):
    resultado = receber_alerta(mocks['casos']['tiktok']['alerta'])
    proposta = mocks['sugestoes']['tiktok']['proposta']
    revisao = AgenteAnalista(lambda *args: pytest.fail("Não deveria chamar o modelo.")).avaliar_analise(resultado, proposta)
    assert revisao['codigo'] == 'fundamentacao_insuficiente'
