"""Consultas por evento, vocabulário temático e termos permitidos para embeddings."""

import re
from unicodedata import normalize


CONSULTAS_EVENTO = {
    'resumo_uso_janela': (
        'foco',
        'smartphone phone usage attention cognitive notifications focus performance associations',
    ),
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


# O vocabulário público delimita o tema e o texto que pode chegar ao modelo local.
INDICIOS_TEMA = {
    'redes_sociais': set(
        'rede redes social sociais media networking sns abstinencia abstinence afeto affect '
        'humor boredom wellbeing academic desempenho substitution substituicao'.split()
    ),
    'foco': set(
        'foco atencao concentration concentracao distracao distraction interromper interrupcao '
        'interrupcoes notificacao notificacoes notifications notification attention cognitive '
        'tarefa task reaction reacao som sons sounds alertas avisos'.split()
    ),
    'sono': set(
        'sono dormir adormecer despertar cama deitar noite noturno madrugada sleep bedtime '
        'latency latencia cochilo insonia shuteye'.split()
    ),
    'trabalho': set(
        'trabalho trabalhador profissionais profissional expediente folga desligamento work '
        'employee employees telepressure detachment engagement responder resposta '
        'disponibilidade cobranca pressionado pressao'.split()
    ),
    'aberturas': set(
        'abertura aberturas alternancia alternar troca trocas pula pular switched switching '
        'frequencia frequency duration duracao'.split()
    ),
    'finalidade': set('finalidade motivacao motivo motivos intencao purpose motivation'.split()),
    'tempo_total': set('total acumulado minutos minutes duracao duration'.split()),
}
TERMOS_DIGITAIS = set(
    'celular celulares aparelhos aparelho smartphone smartphones phone phones mobile tela telas '
    'screen aplicativo aplicativos apps app internet online digital digitalmente mensagens messaging '
    'sns networking telepressure notificacao notificacoes notification notifications'.split()
)
TERMOS_DE_USO = set(
    'uso usar usa use used using controlar restricao restriction restrict restricting reduzir '
    'reducao limitacao limite limits limitar excessivo prevent desligar deixa deixar larga deixado '
    'rolar scroll mexer checar acessos acesso evitam evitar ajustar nudge'.split()
)
CONECTORES_BUSCA = set(
    'a ao as com da das de do dos e em no na o os por para sem fora durante antes depois '
    'after and before during from of on the to without mais menos'.split()
)
EXPRESSOES_TEMATICAS = {
    'redes_sociais': ({'redes', 'sociais'}, {'social', 'media'}),
    'tempo_total': ({'tempo', 'tela'}, {'screen', 'time'}),
}
EXPRESSOES_COM_TEMA = {
    'foco': ({'reaction', 'time'}, {'tempo', 'reacao'}),
    'trabalho': ({'psychological', 'detachment'}, {'desligamento', 'psicologico'}),
}
TERMOS_PUBLICOS = set().union(
    TERMOS_DIGITAIS, TERMOS_DE_USO, CONECTORES_BUSCA, *INDICIOS_TEMA.values(),
    *(grupo for grupos in EXPRESSOES_TEMATICAS.values() for grupo in grupos),
    *(grupo for grupos in EXPRESSOES_COM_TEMA.values() for grupo in grupos),
    {'bem', 'estar', 'demora'},
)


def texto_normalizado(texto: str) -> str:
    return normalize('NFKD', texto.casefold()).encode('ascii', 'ignore').decode()


def tokens_lexicais(texto: str) -> list[str]:
    texto = re.sub(r'\b(?:cbt|tcc)[ -]?ia\b', 'cbtia', texto_normalizado(texto))
    tokens = re.findall(r'[a-z]{3,}|\b(?:19|20)\d{2}\b', texto)
    return [EQUIVALENCIAS.get(termo, termo) for termo in tokens if termo not in PALAVRAS_COMUNS]


def palavras(texto: str) -> set[str]:
    return set(tokens_lexicais(texto))


def consulta_para_embeddings(consulta: str, tema_definido: str | None) -> tuple[set[str], str]:
    """Identifica o tema e mantém, em ordem, só os termos públicos para o modelo."""
    tokens = re.findall(r'[a-z]+', texto_normalizado(consulta))
    termos = set(tokens)
    temas = {
        tema for tema, grupos in EXPRESSOES_TEMATICAS.items() if any(grupo <= termos for grupo in grupos)
    }
    if termos & TERMOS_DIGITAIS:
        descreve_uso = bool(termos & TERMOS_DE_USO)
        for tema, indicios in INDICIOS_TEMA.items():
            comuns = termos & indicios
            if len(comuns) >= 2 or (comuns and descreve_uso):
                temas.add(tema)

    if tema_definido is not None:
        if any(grupo <= termos for grupo in EXPRESSOES_COM_TEMA.get(tema_definido, ())):
            temas.add(tema_definido)
        temas &= {tema_definido}

    consulta_tecnica = ' '.join(termo for termo in tokens if termo in TERMOS_PUBLICOS)
    return temas, consulta_tecnica
