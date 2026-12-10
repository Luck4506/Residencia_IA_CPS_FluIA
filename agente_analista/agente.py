"""Diagnostica alertas e revisa as propostas do Agente de Ação."""

from collections.abc import Callable
import re
from typing import Annotated, Literal

from pydantic import BaseModel, ConfigDict, StringConstraints

from agente_analista.ollama_local import FalhaOllama, responder_ollama
from agente_analista.rag.base import contexto_cientifico, prefixo_cientifico
from agente_analista.perfil.checkins import sinais_para_parecer
from agente_analista.perfil.rotina import contexto_horario_monitor
from agente_analista.sinais.ferramentas import consultar_redes
from agente_analista.perfil.contrato import consentimento_ativo, contexto_declarado, metas_do_evento
from agente_analista.prompts import SYSTEM_PROMPT_DIAGNOSTICO


TextoCurto = Annotated[str, StringConstraints(strip_whitespace=True, min_length=1, max_length=500)]
META_POR_SESSAO = re.compile(
    r'\b(?:limite|meta)\s+(?:de\s+(?:duração|tempo)\s+)?(?:da|de|por)\s+sessão\b',
    re.IGNORECASE,
)
META_DE_TEMPO = re.compile(
    r'\b(?:meta|limite) (?:di[áa]ri[oa]|de (?:uso di[áa]rio|tempo|dura[çc][aã]o))'
    r'|\b(?:limite|meta) de \d+\s*(?:min|hora)|\bsessão .{0,40}durou'
    r'|\btempo (?:planejado|permitido|estipulado)\b', re.IGNORECASE,
)
REFERENCIA_NO_TEXTO = re.compile(
    r'\bFLUIA-[\w-]+|https?://|\b10\.\d{4,9}/|\bet\s+al\.'
    r'|\(\s*(?:[^()\d]{2,70},\s*)?(?:19|20)\d{2}[a-z]?\s*\)',
    re.IGNORECASE,
)
MEDIDA_OU_ROTULO_NA_SINTESE = re.compile(
    r'\b(?:min|seg|minutos?|segundos?|horas?|depend[êe]ncia|transtornos?|doen[çc]as?'
    r'|v[ií]cio|viciad[oa]s?|depress[aã]o|diagn[oó]stico cl[ií]nico|sobrecarga|pielot'
    r'|saud[áa]ve(?:l|is)|risco de sa[úu]de|constantes?|constantemente|cont[íi]nu[oa]s?'
    r'|ininterrupt[oa]s?|uso total (?:di[áa]rio|no dia))\b',
    re.IGNORECASE,
)


# As frases resumem somente conclusões que as regras já verificaram.
FRASES_DO_EVENTO = {
    'resumo_uso_janela': 'O Android observou uso em primeiro plano na janela acompanhada.',
    'limite_diario_app': 'O uso observado do aplicativo ultrapassou a meta diária pessoal.',
    'interrupcoes_estudo': 'As retomadas observadas durante o estudo conflitam com a meta de reduzir interrupções.',
    'uso_profissional': 'O perfil identifica o aplicativo como ferramenta de trabalho.',
    'monitor_foco': 'O monitor comparou a distração observada com o limite da sessão.',
}


class Sintese(BaseModel):
    """Formato da resposta do Ollama ao resumir um diagnóstico."""

    model_config = ConfigDict(strict=True, extra='forbid')

    sintese: TextoCurto
    ids_ctbia: list[str]
    avaliacao_uso: Literal['merece_atencao', 'sem_indicacao', 'inconclusivo']


class Avaliacao(BaseModel):
    """Critérios que o Ollama avalia depois das verificações em Python."""

    model_config = ConfigDict(strict=True, extra='forbid')

    pertinente: bool
    fundamentada: bool
    respeita_perfil: bool
    justificativa: TextoCurto


def contexto_para_modelo(resultado: dict, *, fuso: str | None = None) -> dict:
    analise = resultado['analise']
    perfil = analise['contexto']['perfil'].get('dados', {})
    evento = analise.get('evento_aplicativo') or {}
    uso = analise['contexto']['uso_android']
    horario = contexto_horario_monitor(analise, perfil, uso, fuso) if (
        evento.get('tipo') == 'resumo_uso_janela' and fuso
    ) else None
    return {
        # O resumo completo fica na saída local. A síntese seleciona os sinais autorizados.
        'diagnostico': {
            campo: valor for campo, valor in resultado['diagnostico'].items() if campo != 'checkins'
        },
        'tipo_evento': evento.get('tipo') or analise['script_origem'],
        'perfil': {
            'metas': [
                {campo: meta[campo] for campo in ('descricao', 'limite_diario_minutos', 'contexto')}
                for meta in metas_do_evento(perfil, evento)
            ],
            'preferencias': perfil.get('preferencias', []),
            'habitos_e_prioridades_declarados': perfil.get('habitos_uso', []),
            **contexto_declarado(perfil, uso),
            'limitacoes': [
                {campo: regra[campo] for campo in ('id', 'descricao')}
                for regra in perfil.get('limitacoes', [])
            ],
        },
        # O campo histórico leva as evidências e a situação da recuperação.
        'ctbia': contexto_cientifico(evento, analise['script_origem']),
        **({'horarios_observados_e_rotina': horario} if horario else {}),
    }


def referencia_cientifica(trecho: dict) -> dict:
    campos = (
        'id', 'fonte', 'doi', 'url', 'url_pdf', 'licenca', 'url_licenca', 'pagina', 'origem',
        'natureza', 'papel', 'publicacao', 'paginas_publicacao',
    )
    return {campo: trecho[campo] for campo in campos if campo in trecho}


def exige_sessao_prolongada(texto: str) -> bool:
    # Nos chunks da Ação, SITUAÇÃO descreve os fatos que justificariam a estratégia.
    situacao = re.search(r'^SITUAÇÃO:\s*(.*?)^ESTRATÉGIA:', texto, re.MULTILINE | re.DOTALL | re.IGNORECASE)
    if not situacao:
        return False
    premissa = situacao[1].casefold()
    menciona_sessao = re.search(r'\bsess(?:ão|ões)\b', premissa)
    menciona_duracao = re.search(r'\b(?:duração|prolongad[oa]s?|por mais tempo)\b', premissa)
    return bool(menciona_sessao and menciona_duracao)


class AgenteAnalista:
    """Resume os fatos do diagnóstico e revisa a proposta que volta da Ação."""

    def __init__(self, responder=responder_ollama):
        # Na execução normal usa o Ollama. Os testes podem fornecer respostas simuladas.
        self.responder = responder

    def avaliar_contexto_real(self, fatos: dict, proposta: dict, chunks: list[dict]) -> dict:
        """Revisa cards do app sem ler perfis ou CTBIA simulados da demonstração.

        O consumidor valida autenticação, consentimento e atualidade antes daqui.
        O mesmo contrato pode usar Ollama ou o adaptador Gemini do backend.
        """
        from agente_acao.revisao_semantica import revisar_contexto_real

        def responder(prompt, dados, schema):
            # Mantém a validação Pydantic e o transporte já usados pelo Analista.
            return self.responder(prompt, dados, Avaliacao).model_dump()

        return revisar_contexto_real(fatos, proposta, chunks, responder=responder)

    def completar_diagnostico(
        self, resultado: dict, dados_redes=None, *,
        medicoes_anteriores: dict | None = None,
        confirmar_sinais: Callable[[dict], bool] | None = None,
        exigir_busca_hibrida: bool = False,
        fuso_observado: str | None = None,
        registrar_contexto: bool = False,
    ) -> dict:
        """Acrescenta a síntese ao diagnóstico calculado sobre a análise já iniciada."""
        if resultado['status'] == 'rejeitado':
            return resultado

        base = resultado['diagnostico']
        contexto = resultado['analise']['contexto']
        permitidas = ()
        if contexto['uso_android']['status'] not in {'acesso_negado', 'dados_invalidos'}:
            permitidas = tuple(
                rede for rede, campo in (('pielot', 'prever_pielot'), ('sobrecarga', 'estimar_sobrecarga'))
                if consentimento_ativo(contexto['perfil'], 'analisar_uso_android')
                and consentimento_ativo(contexto['perfil'], campo)
            )
        previsoes = consultar_redes(dados_redes, permitidas=permitidas)
        diagnostico = {
            **base,
            'llm': {'status': 'dispensado'},
            'referencias_ctbia': [],
            'previsoes': previsoes,
            'avaliacao_uso': 'inconclusivo',
            'evidencia_cientifica': 'sem_trechos',
            'estrategia_busca': 'nao_executada',
            'fontes_recuperadas': [],
        }
        if confirmar_sinais is None:
            diagnostico.pop('checkins', None)
        uso = contexto['uso_android']
        if base['status'] == 'inconclusivo' and (
            uso['status'] in {'sem_consentimento', 'dados_invalidos', 'acesso_negado'} or uso.get('pacotes_conflitantes')
        ):
            return {'status': resultado['status'], 'diagnostico': diagnostico}

        dados = contexto_para_modelo(resultado, fuso=fuso_observado)
        evidencia = dados['ctbia']
        por_id = {trecho['id']: trecho for trecho in evidencia['trechos']}
        diagnostico.update(
            evidencia_cientifica=evidencia['status'],
            estrategia_busca=evidencia.get('estrategia_busca', 'nao_executada'),
            fontes_recuperadas=[referencia_cientifica(trecho) for trecho in por_id.values()],
        )
        if exigir_busca_hibrida and (evidencia.get('estrategia_busca') != 'hibrida' or not por_id):
            diagnostico['llm'] = {'status': 'erro', 'mensagem': 'Busca científica híbrida indisponível.'}
            return {'status': resultado['status'], 'diagnostico': diagnostico}
        if base['status'] == 'inconclusivo':
            # A base técnica contextualiza o evento, mas não substitui uma observação ausente.
            return {'status': resultado['status'], 'diagnostico': diagnostico}

        dados['frase_do_evento'] = FRASES_DO_EVENTO[dados['tipo_evento']]
        if dados['tipo_evento'] == 'monitor_foco':
            dados['sessao'] = resultado['analise']['indicadores']
        if medicoes_anteriores:
            dados['resumo_dias_anteriores'] = {
                'precisao': 'estimada, cobertura desconhecida',
                'escopo': 'Janelas com uso observado. Horas são de fim das janelas, não horas exatas de uso.',
                'dias': medicoes_anteriores['dias_anteriores'],
            }
            dados['acumulado_estimado_ate_esta_janela'] = medicoes_anteriores['acumulado_do_dia']
        dados['previsoes'] = {
            rede: previsao for rede, previsao in previsoes.items() if rede in permitidas
        }
        diagnostico['llm'] = {'status': 'ok'}

        sinais = sinais_para_parecer(base.get('checkins', {}))
        if sinais and confirmar_sinais is not None and confirmar_sinais(sinais):
            dados['sinais_longitudinais_autorrelatados'] = sinais
        if registrar_contexto:
            checkins = base.get('checkins', {})
            enviado = dados.get('sinais_longitudinais_autorrelatados')
            diagnostico['contexto_sintese'] = {
                'horario_habitual_dormir': dados['perfil']['horario_habitual_dormir_declarado'],
                'horarios': dados.get('horarios_observados_e_rotina'),
                'apps_estudo': dados['perfil']['apps_declarados_para_estudo'],
                'apps_trabalho': dados['perfil']['apps_declarados_para_trabalho'],
                'prioridades': dados['perfil']['habitos_e_prioridades_declarados'],
                'preferencias': dados['perfil']['preferencias'],
                'checkins': {
                    'status': 'enviados' if enviado else (
                        'sem_consentimento' if not checkins or checkins.get('status') == 'sem_consentimento' else (
                            'personalizacao_desativada' if not checkins.get('personalizacao_autorizada')
                            else 'sem_padrao_elegivel'
                        )
                    ),
                    'indicadores_enviados': enviado or {},
                },
            }
        try:
            diagnostico['dias_historico_enviados_sintese'] = len(
                dados.get('resumo_dias_anteriores', {}).get('dias', [])
            )
            resposta = self.responder(SYSTEM_PROMPT_DIAGNOSTICO, dados, Sintese)
            if not set(resposta.ids_ctbia).issubset(por_id):
                raise FalhaOllama('A síntese citou trechos que não foram recuperados.')
            if REFERENCIA_NO_TEXTO.search(resposta.sintese):
                raise FalhaOllama('A síntese deve informar referências apenas no campo de IDs.')
        except FalhaOllama as erro:
            # Mesmo sem a síntese, o resultado mantém os fatos calculados em Python.
            diagnostico['llm'] = {'status': 'erro', 'mensagem': str(erro)}
        else:
            sintese = ' '.join(resposta.sintese.split())
            # Escopo e medições ficam no texto factual, mesmo se o modelo improvisar.
            meta_inventada = dados['tipo_evento'] == 'interrupcoes_estudo' and META_DE_TEMPO.search(sintese)
            if (any(caractere.isnumeric() for caractere in sintese)
                    or MEDIDA_OU_ROTULO_NA_SINTESE.search(sintese) or meta_inventada):
                diagnostico['llm'] = {
                    'status': 'erro',
                    'sintese': 'omitida_por_escopo',
                    'mensagem': 'A síntese extrapolou o escopo do relato. O parecer permanece inconclusivo.',
                }
                return {'status': resultado['status'], 'diagnostico': diagnostico}
            prefixos_citados = {prefixo_cientifico(por_id[id_citado]) for id_citado in resposta.ids_ctbia}
            prefixo_de_citacao = sintese.startswith(('Na pesquisa, ', 'No modelo, '))
            if (bool(prefixos_citados) != prefixo_de_citacao
                    or any(not sintese.startswith(prefixo) for prefixo in prefixos_citados)):
                diagnostico['llm'] = {
                    'status': 'erro',
                    'mensagem': 'A síntese deve identificar se a citação descreve um modelo ou um achado de pesquisa.',
                }
                return {'status': resultado['status'], 'diagnostico': diagnostico}
            diagnostico['avaliacao_uso'] = resposta.avaliacao_uso
            if registrar_contexto:
                diagnostico['sintese_validada'] = sintese
            diagnostico['texto'] = base['texto'].replace(
                '\nANÁLISE:\n', f'\nANÁLISE:\nSíntese: {sintese}\n\n', 1
            )
            # A ordem das citações fica igual à da resposta, com cada referência uma vez.
            diagnostico['referencias_ctbia'] = [
                {**referencia_cientifica(por_id[referencia]), 'simulado': False}
                for referencia in dict.fromkeys(resposta.ids_ctbia)
            ]

        return {'status': resultado['status'], 'diagnostico': diagnostico}
