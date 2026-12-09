"""Avalia os fatos do alerta e gera o texto recebido pelo Agente de Ação."""

from dataclasses import dataclass
from datetime import timedelta
from typing import Annotated, Literal

from pydantic import BaseModel, ConfigDict, Field, model_validator

from agente_analista.contratos import Texto, ler_horario
from agente_analista.contexto import MENSAGENS_PERFIL
from agente_analista.perfil.contrato import limite_diario_unico, metas_do_evento


TipoEvento = Literal['limite_diario_app', 'interrupcoes_estudo', 'uso_profissional', 'resumo_uso_janela']
Contagem = Annotated[int, Field(ge=0)]


class EventoAplicativo(BaseModel):
    """Dados que o monitor observou sobre um aplicativo durante o alerta."""

    model_config = ConfigDict(extra='forbid', strict=True)

    tipo: TipoEvento
    pacote: Texto
    aberturas: Contagem | None = None
    aberturas_apos_notificacao: Contagem | None = None

    @model_validator(mode='after')
    def conferir_contagens(self):
        proximas = self.aberturas_apos_notificacao
        if proximas is not None and (self.aberturas is None or proximas > self.aberturas):
            raise ValueError('A contagem após notificações exige o total de aberturas e deve caber nele.')
        return self


@dataclass
class Conclusao:
    """Resultado da regra aplicada ao evento, antes de formatar o diagnóstico."""

    status: str
    situacao: str
    contexto: str
    hipotese: str | None = None


def formatar_duracao(duracao_ms: int) -> str:
    horas, restante = divmod(duracao_ms, 3_600_000)
    minutos, restante = divmod(restante, 60_000)
    partes = []

    if horas:
        partes.append(f'{horas} h')
    if minutos:
        partes.append(f'{minutos} min')
    if restante:
        partes.append(f'{restante / 1000:g} s'.replace('.', ','))

    return ' e '.join(partes) or '0 min'


def avaliar_limite_diario(
    evento: dict, app: dict | None, perfil: dict, uso: dict, periodo: dict,
) -> Conclusao:
    limite = limite_diario_unico(perfil, evento['pacote'])
    if limite is None:
        return Conclusao(
            'inconclusivo',
            'Falta um limite diário único para o aplicativo.',
            'Confira as metas de uso associadas ao aplicativo.',
        )

    contexto = f'O usuário definiu um limite diário de {limite} minutos para o aplicativo.'
    if app is None:
        return Conclusao('inconclusivo', 'Falta um total de uso para comparar com a meta.', contexto)

    inicio = ler_horario(periodo['inicio'])
    fim = ler_horario(periodo['fim']).astimezone(inicio.tzinfo)
    # O fim da janela é exclusivo. Se for meia-noite, a medição terminou no dia anterior.
    ultimo_dia_medido = (fim - timedelta(microseconds=1)).date()

    # Totais exatos de uma parte do mesmo dia podem provar excesso, mas não o total do dia.
    if inicio.date() != ultimo_dia_medido or uso.get('precisao') in {'android_aggregated_not_exact', 'simulated'}:
        return Conclusao(
            'inconclusivo',
            'O relatório não permite confirmar quanto desse total pertence ao dia da meta.',
            contexto,
        )

    excesso_ms = app['duracao_ms'] - limite * 60_000
    if excesso_ms <= 0:
        return Conclusao('inconclusivo', 'O uso desta janela não confirma excesso no dia completo.', contexto)

    excesso = formatar_duracao(excesso_ms)
    return Conclusao(
        'confirmado',
        f'O uso de {app["nome"]} no período já ultrapassou o limite diário em {excesso}.',
        contexto,
        'O usuário pode estar tendo dificuldade em manter o limite que definiu.',
    )


def avaliar_estudo(evento: dict, perfil: dict) -> Conclusao:
    # Uma meta de estudo sem lista de aplicativos se aplica a qualquer app.
    contexto = 'O alerta se refere a um período de estudo.'
    if not metas_do_evento(perfil, evento):
        return Conclusao('inconclusivo', 'Falta uma meta de estudo aplicável ao alerta.', contexto)
    aberturas = evento.get('aberturas')
    if aberturas is None or aberturas < 2:
        return Conclusao('inconclusivo', 'Os dados disponíveis não confirmam acessos recorrentes.', contexto)

    hipotese = None
    if evento.get('aberturas_apos_notificacao'):
        hipotese = 'As notificações podem ter estimulado algumas aberturas. A proximidade não comprova causalidade.'

    return Conclusao(
        'confirmado',
        'Houve acessos recorrentes durante o estudo, em conflito com a meta de evitar interrupções.',
        contexto,
        hipotese,
    )


def avaliar_trabalho(evento: dict, perfil: dict) -> Conclusao:
    contexto = 'O alerta se refere ao horário de trabalho.'
    if evento['pacote'] not in perfil.get('aplicativos_de_trabalho', []):
        return Conclusao('inconclusivo', 'Falta confirmar a finalidade profissional do aplicativo no perfil.', contexto)

    return Conclusao(
        'sem_evidencia_de_prejuizo',
        'O aplicativo consta no perfil como uma ferramenta de trabalho. Os dados disponíveis não indicam prejuízo às tarefas.',
        contexto,
        'A frequência de uso pode estar relacionada à comunicação profissional.' if evento.get('aberturas') else None,
    )


def avaliar_sessao_foco(indicadores: dict) -> Conclusao:
    uso = indicadores.get('minutos_distraidos')
    limite = indicadores.get('limite_distracao')
    contexto = 'Limite de distração configurado para a sessão de foco.'

    if uso is None or limite is None or min(uso, limite) < 0:
        return Conclusao('inconclusivo', 'O monitor não informou valores válidos de uso e limite da sessão.', contexto)

    status = 'confirmado' if uso > limite else 'nao_confirmado'
    situacao = f'O monitor de foco registrou {uso:g} min fora do foco para um limite de {limite:g} min.'
    return Conclusao(status, situacao, contexto)


TEXTOS_CONCLUSAO = {
    'confirmado': 'Os dados disponíveis sustentam a situação identificada neste alerta.',
    'nao_confirmado': 'Os dados disponíveis não indicam que o limite da sessão tenha sido ultrapassado.',
    'inconclusivo': 'Faltam dados para confirmar a situação descrita no alerta.',
    'sem_evidencia_de_prejuizo': 'Não há evidências suficientes para classificar o comportamento como prejudicial ou recomendar uma intervenção.',
}


def formatar_lista(itens: list[str]) -> str:
    return '\n'.join(f'- {item}' for item in itens)


def gerar_diagnostico(analise: dict) -> dict:
    """Monta o diagnóstico com os dados do alerta, do perfil e do relatório de uso."""
    contexto = analise['contexto']
    consulta_perfil = contexto['perfil']
    perfil = consulta_perfil.get('dados', {})
    uso = contexto['uso_android']
    periodo = analise['periodo_uso']
    evento = analise.get('evento_aplicativo')
    app = None
    observacoes = []
    limitacoes = []

    # Registra o que cada fonte conseguiu informar para explicar a conclusão.
    problema_perfil = MENSAGENS_PERFIL.get(consulta_perfil['status'])
    if consulta_perfil['status_metas'] == 'ausentes':
        limitacoes.append('O perfil não tem metas cadastradas.')

    if uso['status'] != 'disponivel':
        limitacoes.append(f"Dados de uso do Android: {uso['status'].replace('_', ' ')}.")

    if uso.get('precisao') == 'android_aggregated_not_exact':
        limitacoes.append(
            'O Android retorna totais agregados, com possibilidade de incluir parte do uso fora da janela solicitada.'
        )

    if problema_perfil:
        ocorrencia = 'Análise de uso não iniciada.'
        conclusao = Conclusao('inconclusivo', problema_perfil, 'A análise depende de um perfil válido.')
    elif uso['status'] == 'sem_consentimento':
        ocorrencia = 'Análise de uso não iniciada.'
        conclusao = Conclusao(
            'inconclusivo', 'O perfil não autoriza a análise do relatório de uso do Android.',
            'A análise de uso depende de consentimento.',
        )
    elif uso['status'] in {'dados_invalidos', 'acesso_negado'}:
        # Nem as contagens do alerta resolvem um conflito de usuário ou de período.
        ocorrencia = 'Análise de uso interrompida.'
        motivo = 'O relatório de uso é inválido ou incompatível com o alerta.'
        if uso['status'] == 'acesso_negado':
            motivo = 'O acesso ao relatório de uso foi negado.'
        conclusao = Conclusao('inconclusivo', motivo, 'Confira a origem e a autorização do relatório.')
    elif evento and evento['tipo'] == 'resumo_uso_janela':
        app = next((item for item in uso.get('aplicativos', []) if item['pacote'] == evento['pacote']), None)
        ocorrencia = 'Janela periódica com uso em primeiro plano observado.'
        contexto_janela = 'O horário não informa finalidade, rotina, descanso ou impacto sobre o sono.'
        limitacoes.append('Estimativa por transições de primeiro plano. A cobertura de eventos é desconhecida.')
        limitacoes.append('A janela repassa até três apps observados. O resumo não mede uso total do aparelho.')
        if app and uso['status'] == 'disponivel' and uso.get('precisao') == 'android_events_estimated':
            for item in uso['aplicativos']:
                total = formatar_duracao(item['duracao_ms'])
                continuo = item.get('maior_continuo_ms')
                trechos = 'sem duração contínua disponível' if continuo is None else formatar_duracao(continuo)
                curso = 'em curso' if item['em_curso_no_fim'] else 'sem continuidade observada'
                observacoes.append(
                    f"{item['pacote']}: {total} estimado nesta janela, {item['trechos_observados']} trecho(s) "
                    f"observado(s). Maior intervalo contínuo estimado: {trechos}. No fim da janela: {curso}."
                )
            limitacoes.append('O intervalo contínuo pode começar antes desta janela se a retomada foi observada.')
            conclusao = Conclusao('confirmado', ocorrencia, contexto_janela)
        else:
            conclusao = Conclusao('inconclusivo', 'A observação não pôde ser confirmada.', contexto_janela)
    elif evento:
        app = next(
            (item for item in uso.get('aplicativos', []) if item['pacote'] == evento['pacote']),
            None,
        )

        if app is None:
            limitacoes.append('O relatório não contém um total utilizável para o aplicativo do alerta.')

        aberturas = evento.get('aberturas')
        if aberturas is None:
            ocorrencia = 'Quantidade de aberturas não informada pelo script.'
        elif analise.get('script_origem') == 'android_local_estudo':
            ocorrencia = f'A consulta registrou retomadas observadas no período de estudo: {aberturas}.'
            observacoes.append(ocorrencia)
            limitacoes.append('A cobertura dos eventos é desconhecida. Não há total de lançamentos ou duração de sessão.')
        else:
            palavra = 'abertura' if aberturas == 1 else 'aberturas'
            janela = ler_horario(periodo['fim']) - ler_horario(periodo['inicio'])
            duracao_janela = formatar_duracao(int(janela.total_seconds() * 1000))
            ocorrencia = f'O script registrou {aberturas} {palavra} em {duracao_janela}.'
            observacoes.append(ocorrencia)

        proximas = evento.get('aberturas_apos_notificacao')
        if proximas == 1:
            observacoes.append('Uma abertura ocorreu próxima a uma notificação, segundo o script.')
        elif proximas is not None:
            observacoes.append(f'{proximas} aberturas ocorreram próximas a notificações, segundo o script.')

        tipo = evento['tipo']
        if tipo == 'limite_diario_app':
            conclusao = avaliar_limite_diario(evento, app, perfil, uso, periodo)
        elif tipo == 'interrupcoes_estudo':
            conclusao = avaliar_estudo(evento, perfil)
        else:
            conclusao = avaliar_trabalho(evento, perfil)
    elif analise['script_origem'] == 'monitor_foco':
        conclusao = avaliar_sessao_foco(analise['indicadores'])
        ocorrencia = conclusao.situacao

        if conclusao.status != 'inconclusivo':
            observacoes.append(ocorrencia)
    else:
        ocorrencia = analise['motivo']
        conclusao = Conclusao(
            'inconclusivo',
            'O alerta não especifica um tipo de evento que possa ser avaliado.',
            'Informações disponíveis no alerta recebido.',
        )

    duracao = formatar_duracao(app['duracao_ms']) if app else 'não informada'
    if app:
        observacoes.append(f'Tempo em primeiro plano informado no relatório: {duracao}.')
    if uso.get('origem') == 'SIMULATED':
        observacoes.append('O relatório consultado usa dados simulados.')

    objetivos = [meta['descricao'] for meta in metas_do_evento(perfil, evento or {})]
    objetivos.extend(perfil.get('preferencias', []))
    texto_objetivos = formatar_lista(objetivos or ['Nenhum objetivo informado.'])
    texto_observacoes = formatar_lista(observacoes or ['Nenhuma medição disponível para confirmar o evento.'])
    hipotese = conclusao.hipotese or 'Nenhuma hipótese sustentada pelos dados disponíveis.'

    aplicativo = evento['pacote'] if evento else 'Sessão de foco'
    if app:
        aplicativo = app['nome']

    # O Analista usa a seção ANÁLISE para inserir a síntese da LLM depois.
    secoes = [
        'DIAGNÓSTICO DO USUÁRIO',
        f'OBJETIVOS DO USUÁRIO:\n{texto_objetivos}',
        (
            'EVENTO DETECTADO:\n'
            f'- Aplicativo: {aplicativo}.\n'
            f'- Ocorrência: {ocorrencia}\n'
            f'- Duração total: {duracao}.\n'
            f'- Contexto: {conclusao.contexto} Período: {periodo["inicio"]} a {periodo["fim"]}.'
        ),
        f'SITUAÇÃO IDENTIFICADA:\n{conclusao.situacao}',
        f'ANÁLISE:\nObservações:\n{texto_observacoes}',
        f'Hipóteses:\n- {hipotese}',
    ]

    if limitacoes:
        secoes.append(f'Limitações:\n{formatar_lista(limitacoes)}')

    secoes.append(f'CONCLUSÃO:\n{TEXTOS_CONCLUSAO[conclusao.status]}')

    return {'status': conclusao.status, 'texto': '\n\n'.join(secoes)}
