"""Recupera evidências científicas do acervo local do Analista."""

from collections import Counter
from math import log
import re
from unicodedata import normalize

from ingestao_analista import CATALOGO, carregar_base


CONSULTAS_EVENTO = {
    'limite_diario_app': (
        'redes_sociais',
        'social media networking restriction restrict restricting limits daily minutes '
        'wellbeing affect academic performance substitution messaging outcomes autorregulação digital',
    ),
    'interrupcoes_estudo': (
        'foco',
        'smartphone notifications notification attention cognitive task sounds slower '
        'control trials performance reaction time rare frequent effect',
    ),
    'uso_profissional': (
        'trabalho',
        'work employee employees messages telepressure engagement detachment smartphone',
    ),
}

# O monitor fala em português e o acervo inicial está em inglês.
EQUIVALENCIAS = {
    'abertura': 'opening', 'aberturas': 'opening', 'alternancia': 'switched',
    'aplicativo': 'apps', 'aplicativos': 'apps', 'atencao': 'attention',
    'cama': 'bedtime', 'celular': 'phone', 'dormir': 'bedtime',
    'duracao': 'duration', 'estudo': 'study', 'frequencia': 'frequency',
    'horario': 'time', 'limitacao': 'restriction', 'limite': 'restriction',
    'mensagens': 'messaging', 'notificacao': 'notification', 'notificacoes': 'notification',
    'notifications': 'notification', 'noite': 'night', 'noturno': 'night',
    'phones': 'phone', 'redes': 'networking', 'restricao': 'restriction', 'sono': 'sleep',
    'smartphone': 'phone', 'smartphones': 'phone',
    'tela': 'screen', 'tempo': 'time', 'trabalho': 'work', 'uso': 'use',
}

PALAVRAS_COMUNS = set(
    'about after before between could from have more only some that their then these they '
    'this those than through used using were what when which while will with would '
    'ainda antes aos como das dos durante entre mais muito para pelas pelos pelo pois '
    'qual quando que seis sem seus sobre suas tem uma umas uns'.split()
)


def palavras(texto: str) -> set[str]:
    texto = normalize('NFKD', texto.casefold()).encode('ascii', 'ignore').decode()
    texto = re.sub(r'\b(?:cbt|tcc)[ -]?ia\b', 'cbtia', texto)
    termos = set(re.findall(r'[a-z]{3,}|\b(?:19|20)\d{2}\b', texto)) - PALAVRAS_COMUNS
    return {EQUIVALENCIAS.get(termo, termo) for termo in termos}


def classificar_trechos(trechos: list[dict], consulta: set[str], minimo_termos: int) -> list[dict]:
    passagens = [trecho for trecho in trechos if trecho['origem'] == 'trecho_pdf']
    palavras_trechos = [palavras(trecho['texto']) for trecho in passagens]
    frequencias = Counter(termo for termos in palavras_trechos for termo in termos)
    candidatos = []
    for trecho, termos in zip(passagens, palavras_trechos):
        comuns = termos & consulta
        if len(comuns) >= minimo_termos:
            peso = sum(log(1 + len(passagens) / frequencias[termo]) for termo in sorted(comuns))
            candidatos.append((peso, trecho))
    candidatos.sort(key=lambda item: (-item[0], item[1]['id']))

    # Um trecho por artigo dá espaço a desenhos e resultados diferentes na mesma consulta.
    por_doi = {}
    for _, trecho in candidatos:
        por_doi.setdefault(trecho['doi'], trecho)
    return list(por_doi.values())


def prefixo_cientifico(trecho: dict) -> str:
    return 'No modelo, ' if trecho.get('natureza') == 'modelo_conceitual' else 'Na pesquisa, '


def recuperar(consulta: str, limite: int, minimo_termos: int, tema: str | None) -> dict:
    minimo_termos = max(1, minimo_termos)
    termos = palavras(consulta)
    if not termos or limite < 1:
        return {'simulado': False, 'status': 'sem_trechos', 'trechos': []}
    try:
        trechos, falhas = carregar_base(CATALOGO, tema)
    except (OSError, ValueError):
        return {'simulado': False, 'status': 'base_indisponivel', 'trechos': []}

    # A referência só participa quando a consulta contém todos os termos de um grupo curado.
    referencias = [
        {campo: valor for campo, valor in trecho.items() if campo != 'consultas'}
        for trecho in trechos
        if any(grupo and grupo <= termos for grupo in map(palavras, trecho.get('consultas', ())))
    ]
    principais = [ref for ref in referencias if ref['papel'] == 'principal']
    complementares = [ref for ref in referencias if ref['papel'] == 'complementar']
    passagens = classificar_trechos(trechos, termos, minimo_termos)
    resultados = (principais + passagens + complementares)[:limite]
    if resultados:
        status = 'recuperado_parcial' if falhas else 'recuperado'
    else:
        status = 'base_indisponivel' if falhas else 'sem_trechos'
    return {'simulado': False, 'status': status, 'trechos': resultados}


def buscar_evidencias(consulta: str, limite: int = 3, minimo_termos: int = 2,
                      *, tema: str | None = None) -> list[dict]:
    return recuperar(consulta, limite, minimo_termos, tema)['trechos']


def contexto_cientifico(evento: dict, script_origem: str | None = None) -> dict:
    # Só sinais com escopo definido formam consultas. O horário avulso não informa sono.
    tipo = evento.get('tipo') or ('interrupcoes_estudo' if script_origem == 'monitor_foco' else '')
    tema, consulta = CONSULTAS_EVENTO.get(tipo, (None, ''))
    return recuperar(consulta, limite=3, minimo_termos=2, tema=tema)
