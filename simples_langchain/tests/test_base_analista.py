from shutil import copyfile

import pytest
from pypdf import PdfReader

import base_analista
from analista_ollama import formato_resposta
from base_analista import buscar_evidencias, contexto_cientifico
from ingestao_analista import CATALOGO, Fonte, carregar_base, extrair_pdf, ler_catalogo, normalizar_extracao
from prototipo_analista import AgenteAnalista, DADOS, Sintese, ler_json


YOUNG_MODELO = '10.1891/0889-8391.25.4.304'
YOUNG_ESTUDO = '10.1556/JBA.2.2013.4.3'


def test_ingestao_reproduz_ids_e_texto_da_pagina_do_pdf():
    origem = {fonte.doi: fonte for fonte in ler_catalogo(CATALOGO) if isinstance(fonte, Fonte)}
    trechos, falhas = carregar_base(CATALOGO)
    assert not falhas
    assert len(origem) == 8
    assert len({trecho['id'] for trecho in trechos}) == len(trechos)
    extrair_pdf.cache_clear()
    assert carregar_base(CATALOGO) == (trechos, {})

    for doi, fonte in origem.items():
        pdf = PdfReader(CATALOGO.with_name(f'{fonte.chave}.pdf'))
        passagens = [trecho for trecho in trechos if trecho['doi'] == doi]
        assert {trecho['pagina'] for trecho in passagens} == {r.pagina for r in fonte.recortes}
        for passagem in passagens:
            pagina = passagem['pagina']
            assert passagem['texto'] in normalizar_extracao(pdf.pages[pagina - 1].extract_text())
            assert passagem['origem'] == 'trecho_pdf'
            assert passagem['licenca'] == 'CC BY 4.0'
            assert passagem['url'].startswith('https://')


def test_busca_por_evento_recupera_achados_distintos_sem_misturar_escopos():
    meta = contexto_cientifico({'tipo': 'limite_diario_app'})
    assert meta['status'] == 'recuperado'
    por_doi = {trecho['doi']: trecho for trecho in meta['trechos']}
    assert list(por_doi) == [YOUNG_MODELO, '10.1371/journal.pone.0272416', '10.1371/journal.pone.0293467']
    assert 'instant messaging' in por_doi['10.1371/journal.pone.0272416']['texto']
    texto_afeto = por_doi['10.1371/journal.pone.0293467']['texto']
    assert 'positive affect' in texto_afeto and 'negative affect' in texto_afeto

    foco = contexto_cientifico({'tipo': 'interrupcoes_estudo'})
    assert foco == contexto_cientifico({}, 'monitor_foco')
    assert [trecho['doi'] for trecho in foco['trechos']] == ['10.1371/journal.pone.0277220']
    profissional = contexto_cientifico({'tipo': 'uso_profissional'})
    assert [trecho['doi'] for trecho in profissional['trechos']] == ['10.3389/fpsyg.2018.01808']


def test_consulta_lexical_recupera_sono_e_trocas_de_apps_com_pagina():
    sono = buscar_evidencias('sono celular cama dormir duração', tema='sono')
    assert {trecho['doi'] for trecho in sono} == {
        '10.1371/journal.pone.0228756', '10.1186/s12966-024-01698-0', '10.3389/fpsyt.2025.1602997',
    }
    aberturas = buscar_evidencias('apps switched frequency duration minutes', tema='aberturas')
    assert len(aberturas) == 1
    assert aberturas[0]['pagina'] == 5
    assert aberturas[0]['doi'] == '10.1057/s41599-021-00863-1'


def test_busca_sem_relacao_nao_inventa_fonte():
    assert buscar_evidencias('reparo de bicicleta') == []
    assert contexto_cientifico({'tipo': 'reparo de bicicleta', 'pacote': 'redes sociais'})['trechos'] == []
    assert contexto_cientifico({'hora': '23:00'})['status'] == 'sem_trechos'


@pytest.mark.parametrize('consulta', ['CBT-IA', 'TCC IA', 'CBTIA', 'autorregulação do uso da internet'])
def test_modelo_de_young_tem_prioridade_em_consultas_pertinentes(consulta):
    refs = buscar_evidencias(consulta, limite=1)
    assert [trecho['doi'] for trecho in refs] == [YOUNG_MODELO]


def test_estudo_de_resultados_e_complementar_e_tem_proveniencia_propria():
    modelo, estudo = buscar_evidencias('resultados clínicos da CBT-IA', tema='cbt_ia')
    assert (modelo['doi'], estudo['doi']) == (YOUNG_MODELO, YOUNG_ESTUDO)
    assert modelo['papel'] == 'principal'
    assert estudo['papel'] == 'complementar'
    assert modelo['natureza'] == 'modelo_conceitual'
    assert estudo['natureza'] == 'estudo_clinico'
    assert modelo['paginas_publicacao'] == '304–312'
    assert estudo['paginas_publicacao'] == '209–215'
    assert modelo['url_licenca'] is None
    assert modelo['url_pdf'].endswith('/JCP.CBT-IA.pdf')
    assert estudo['url'] == estudo['url_licenca'] == 'https://pmc.ncbi.nlm.nih.gov/articles/PMC4154573/'
    assert 'sem grupo de comparação' in estudo['limites']
    for ref in (modelo, estudo):
        assert ref['origem'] == 'sintese_bibliografica'
        assert ref['pagina'] is None
        assert '-SINTESE-' in ref['id']
    assert not CATALOGO.with_name('young-2011.pdf').exists()
    assert not CATALOGO.with_name('young-2013.pdf').exists()

    assert [trecho['doi'] for trecho in buscar_evidencias('Young 2013', tema='cbt_ia')] == [YOUNG_ESTUDO]
    assert [trecho['doi'] for trecho in buscar_evidencias('CBT-IA', tema='cbt_ia')] == [YOUNG_MODELO]


@pytest.mark.parametrize('consulta', [
    'sono celular antes de dormir',
    'notificação celular atenção',
    'comunicação no trabalho',
    'uso de redes sociais e bem-estar',
])
def test_consultas_a_outros_topicos_nao_promovem_young(consulta):
    assert all(
        trecho['origem'] == 'trecho_pdf' for trecho in buscar_evidencias(consulta)
    )


@pytest.mark.parametrize(('prefixo', 'aceita'), [('No modelo, ', True), ('Na pesquisa, ', False)])
def test_citacao_de_young_preserva_a_origem_da_sintese(prefixo, aceita):
    alerta = ler_json(DADOS / 'exemplos_diagnostico.json')['tiktok']['alerta']

    def responder(prompt, dados, esquema):
        modelo = dados['ctbia']['trechos'][0]
        assert modelo['doi'] == YOUNG_MODELO
        alternativa = formato_resposta(esquema, dados)['anyOf'][1]['properties']
        assert 'No modelo, ' in alternativa['sintese']['pattern']
        assert modelo['id'] in alternativa['ids_ctbia']['items']['enum']
        return esquema(
            sintese=f'{prefixo}o acompanhamento da rotina faz parte da mudança de hábitos.',
            avaliacao_uso='merece_atencao',
            ids_ctbia=[modelo['id']],
        )

    diag = AgenteAnalista(responder).criar_diagnostico(alerta)['diagnostico']
    fonte = diag['fontes_recuperadas'][0]
    assert fonte['origem'] == 'sintese_bibliografica'
    assert fonte['pagina'] is None
    assert fonte['paginas_publicacao'] == '304–312'
    assert diag['llm']['status'] == ('ok' if aceita else 'erro')
    assert diag['referencias_ctbia'] == ([{**fonte, 'simulado': False}] if aceita else [])


def test_ausencia_e_alteracao_de_pdfs_invalidam_as_fontes_mesmo_apos_consulta(tmp_path, monkeypatch):
    catalogo = tmp_path / CATALOGO.name
    catalogo.write_text(CATALOGO.read_text(encoding='utf-8'), encoding='utf-8')
    monkeypatch.setattr(base_analista, 'CATALOGO', catalogo)
    evento = {'tipo': 'limite_diario_app'}
    arquivos = ['collis-eggers-2022.pdf', 'wadsley-ihssen-2023.pdf']
    for nome in arquivos:
        copyfile(CATALOGO.with_name(nome), tmp_path / nome)

    assert contexto_cientifico(evento)['status'] == 'recuperado'
    (tmp_path / arquivos[0]).unlink()
    parcial = contexto_cientifico(evento)
    assert parcial['status'] == 'recuperado_parcial'
    assert [trecho['doi'] for trecho in parcial['trechos']] == [YOUNG_MODELO, '10.1371/journal.pone.0293467']

    (tmp_path / arquivos[1]).write_bytes(b'PDF substituido em teste')
    parcial = contexto_cientifico(evento)
    assert parcial['status'] == 'recuperado_parcial'
    assert [trecho['doi'] for trecho in parcial['trechos']] == [YOUNG_MODELO]


def test_ausencia_de_catalogo_preserva_fatos_do_alerta(tmp_path, monkeypatch):
    monkeypatch.setattr(base_analista, 'CATALOGO', tmp_path / 'ausente.json')
    alerta = ler_json(DADOS / 'exemplos_diagnostico.json')['tiktok']['alerta']

    def responder(prompt, dados, esquema):
        assert dados['ctbia']['trechos'] == []
        assert formato_resposta(esquema, dados)['properties']['ids_ctbia']['maxItems'] == 0
        return esquema(sintese='O uso observado ultrapassou a meta pessoal.', ids_ctbia=[],
                       avaliacao_uso='merece_atencao')

    diagnostico = AgenteAnalista(responder).criar_diagnostico(alerta)['diagnostico']
    assert diagnostico['status'] == 'confirmado'
    assert diagnostico['evidencia_cientifica'] == 'base_indisponivel'
    assert diagnostico['llm']['status'] == 'ok'
    assert diagnostico['fontes_recuperadas'] == diagnostico['referencias_ctbia'] == []


def test_esquema_do_ollama_limita_os_ids_da_consulta():
    ctbia = contexto_cientifico({'tipo': 'limite_diario_app'})
    formato = formato_resposta(Sintese, {'ctbia': ctbia})['properties']['ids_ctbia']
    assert formato['items']['enum'] == [trecho['id'] for trecho in ctbia['trechos']]

    formato_vazio = formato_resposta(Sintese, {'ctbia': {'trechos': []}})
    assert formato_vazio['properties']['ids_ctbia']['maxItems'] == 0


@pytest.mark.parametrize('caso', ['inventada', 'outro_tema', 'autor_e_ano', 'doi_no_texto', 'id_no_texto'])
def test_analista_recusa_citacoes_invalidas(caso):
    alerta = ler_json(DADOS / 'exemplos_diagnostico.json')['tiktok']['alerta']
    sintese = 'A meta foi excedida.'

    def responder(prompt, dados, esquema):
        id_valido = dados['ctbia']['trechos'][0]['id']
        if caso == 'inventada':
            ids = ['FLUIA-INVENTADA-P001-123456789012']
        elif caso == 'outro_tema':
            ids = [contexto_cientifico({'tipo': 'interrupcoes_estudo'})['trechos'][0]['id']]
        else:
            ids = [id_valido]
        texto = {
            'autor_e_ano': 'A meta foi excedida (Silva, 2020).',
            'doi_no_texto': 'A meta foi excedida. DOI 10.9999/fonte.',
            'id_no_texto': f'A meta foi excedida. Referência {id_valido}.',
        }.get(caso, sintese)
        return Sintese(sintese=texto, ids_ctbia=ids, avaliacao_uso='merece_atencao')

    diagnostico = AgenteAnalista(responder).criar_diagnostico(alerta)['diagnostico']
    assert diagnostico['llm']['status'] == 'erro'
    assert diagnostico['referencias_ctbia'] == []
    assert diagnostico['avaliacao_uso'] == 'inconclusivo'
    assert 'Síntese:' not in diagnostico['texto']


@pytest.mark.parametrize(('cenario', 'texto'), [
    ('tiktok', 'O uso total no dia foi de 58 minutos.'),
    ('tiktok', 'O limite foi de ½ hora.'),
    ('tiktok', 'O aplicativo foi usado por meia hora.'),
    ('tiktok', 'O padrão de uso comprova dependência.'),
    ('tiktok', 'O uso do aplicativo revela vício.'),
    ('instagram', 'As interrupções excederam a meta diária definida.'),
    ('whatsapp', 'O uso do app foi constante durante o trabalho.'),
])
def test_omite_sintese_que_extrapola_os_fatos_do_alerta(cenario, texto):
    alerta = ler_json(DADOS / 'exemplos_diagnostico.json')[cenario]['alerta']
    avaliacao = 'merece_atencao' if cenario == 'tiktok' else 'sem_indicacao'

    def responder(prompt, dados, esquema):
        return esquema(sintese=texto, ids_ctbia=[dados['ctbia']['trechos'][0]['id']],
                       avaliacao_uso=avaliacao)

    diagnostico = AgenteAnalista(responder).criar_diagnostico(alerta)['diagnostico']
    assert diagnostico['llm']['sintese'] == 'omitida_por_escopo'
    assert diagnostico['llm']['status'] == 'erro'
    assert diagnostico['avaliacao_uso'] == 'inconclusivo'
    assert diagnostico['referencias_ctbia'] == []
    assert 'Síntese:' not in diagnostico['texto']


def test_cache_nao_valida_doi_trocado_na_mesma_edicao():
    from ingestao_analista import indexar_fonte

    fonte = ler_catalogo(CATALOGO)[0]
    assert indexar_fonte(fonte, CATALOGO.parent)
    trocada = fonte.model_copy(update={'doi': '10.1371/journal.pone.9999999'})
    with pytest.raises(ValueError, match='DOI'):
        indexar_fonte(trocada, CATALOGO.parent)


def test_referencia_a_estudo_nao_justifica_meta_pessoal():
    alerta = ler_json(DADOS / 'exemplos_diagnostico.json')['tiktok']['alerta']

    def responder(prompt, dados, esquema):
        return esquema(sintese=dados['frase_do_evento'], ids_ctbia=[dados['ctbia']['trechos'][0]['id']],
                       avaliacao_uso='merece_atencao')

    diag = AgenteAnalista(responder).criar_diagnostico(alerta)['diagnostico']
    assert diag['llm']['status'] == 'erro'
    assert diag['fontes_recuperadas']
    assert diag['referencias_ctbia'] == []
    assert diag['avaliacao_uso'] == 'inconclusivo'
