
"""Diagnostica alertas e revisa as propostas do Agente de Ação."""

import argparse
from collections.abc import Callable
import json
import re
import sys
from pathlib import Path
from typing import Annotated, Literal

from pydantic import BaseModel, ConfigDict, StringConstraints, ValidationError

from analista import receber_alerta
from analista_ollama import FalhaOllama, responder_ollama
from base_analista import contexto_cientifico, prefixo_cientifico
from checkins_analista import sinais_para_parecer
from contrato_acao import (
    ParametrosBloqueio,
    ParametrosEnviarNotificacao,
    ParametrosLembrete,
    ParametrosNotificacoes,
    PropostaAcao,
)
from ferramentas_analista import consultar_redes
from perfis_analista import consentimento_ativo, metas_do_evento
from prompts_analista import SYSTEM_PROMPT_AVALIACAO, SYSTEM_PROMPT_DIAGNOSTICO


DADOS = Path(__file__).with_name('dados_analista')
TextoCurto = Annotated[str, StringConstraints(strip_whitespace=True, min_length=1, max_length=500)]
CABECALHOS_MD = re.compile(r'^ {0,3}#{1,6}[ \t]+(.+?)[ \t]*#*[ \t]*$', re.MULTILINE)
CHUNK_ID = re.compile(r'\bchunk[ \t_-]+([0-9]{1,3})\b', re.IGNORECASE)
META_POR_SESSAO = re.compile(
    r'\b(?:limite|meta)\s+(?:de\s+(?:duração|tempo)\s+)?(?:da|de|por)\s+sessão\b',
    re.IGNORECASE,
)
META_DE_TEMPO = re.compile(
    r'\b(?:meta|limite) (?:di[áa]ri[oa]|de (?:uso di[áa]rio|tempo|dura[çc][aã]o))'
    r'|\b(?:limite|meta) de \d+\s*(?:min|hora)|\bsessão .{0,40}durou'
    r'|\btempo (?:planejado|permitido|estipulado)\b', re.IGNORECASE,
)
SILENCIAR_AVISOS = re.compile(
    r'^(?:silenciar|silenciamento|desativar|desativação|desligar|desligamento)\b.*\b(?:notificações|avisos)\b',
    re.IGNORECASE,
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
    'limite_diario_app': 'O uso observado do aplicativo ultrapassou a meta diária pessoal.',
    'interrupcoes_estudo': 'As aberturas observadas durante o estudo conflitam com a meta de reduzir interrupções.',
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


def ler_json(caminho: Path):
    return json.loads(caminho.read_text(encoding='utf-8'))


def contexto_para_modelo(resultado: dict) -> dict:
    analise = resultado['analise']
    perfil = analise['contexto']['perfil'].get('dados', {})
    evento = analise.get('evento_aplicativo') or {}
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
            'limitacoes': [
                {campo: regra[campo] for campo in ('id', 'descricao')}
                for regra in perfil.get('limitacoes', [])
            ],
        },
        # O campo histórico leva as evidências e a situação da recuperação.
        'ctbia': contexto_cientifico(evento, analise['script_origem']),
    }


def referencia_cientifica(trecho: dict) -> dict:
    campos = (
        'id', 'fonte', 'doi', 'url', 'url_pdf', 'licenca', 'url_licenca', 'pagina', 'origem',
        'natureza', 'papel', 'publicacao', 'paginas_publicacao',
    )
    return {campo: trecho[campo] for campo in campos if campo in trecho}


def secoes_sugestao(markdown: str) -> dict[str, str]:
    """Lê as seções das propostas antigas que chegavam em Markdown."""
    partes = CABECALHOS_MD.split(markdown)
    titulos = partes[1::2]
    conteudos = partes[2::2]
    return {
        titulo.strip().casefold(): conteudo.strip()
        for titulo, conteudo in zip(titulos, conteudos)
    }


def normalizar_id_chunk(id_chunk: str) -> str:
    """Converte referências como `CHUNK 14` no identificador `14`."""
    correspondencia = CHUNK_ID.fullmatch(id_chunk)
    return f'{int(correspondencia[1]):02d}' if correspondencia else id_chunk


def decisao(aceita: bool, codigo: str, justificativa: str, **detalhes) -> dict:
    return {
        'decisao': 'aceita' if aceita else 'recusada',
        'codigo': codigo,
        'justificativa': justificativa,
        **detalhes,
    }


def aplicativo_confere(proposta: PropostaAcao, analise: dict) -> bool:
    """Confere o aplicativo indicado nos parâmetros da ferramenta, quando houver."""
    evento = analise.get('evento_aplicativo') or {}
    pacote_alerta = evento.get('pacote')
    parametros = proposta.metodo_acao.parametros

    pacote_informado = getattr(parametros, 'pacote', None)
    if pacote_informado is not None and pacote_informado != pacote_alerta:
        return False

    nome_informado = getattr(parametros, 'aplicativo', None)
    if nome_informado is None or not pacote_alerta:
        return True

    # A ferramenta pode receber o nome mostrado no Android ou o identificador do pacote.
    nome_informado = nome_informado.casefold()
    if nome_informado == pacote_alerta.casefold():
        return True

    uso = analise['contexto']['uso_android']
    return any(
        app['pacote'] == pacote_alerta and app['nome'].casefold() == nome_informado
        for app in uso.get('aplicativos', [])
    )


def conferir_regras_da_proposta(proposta: PropostaAcao, analise: dict) -> dict | None:
    """Devolve o motivo da recusa quando a proposta contradiz os dados do alerta."""
    metodo = proposta.metodo_acao
    descricao = metodo.acao.casefold()
    if descricao == 'null' or CHUNK_ID.fullmatch(descricao.removeprefix('recuperado ').removeprefix('o ')):
        return decisao(
            False, 'sugestao_invalida',
            'A proposta trouxe uma ferramenta, mas não descreveu a ação correspondente.',
        )

    evento = analise.get('evento_aplicativo') or {}
    mensagem = getattr(metodo.parametros, 'mensagem', '')
    texto_metodo = f'{metodo.acao} {mensagem}'
    if evento.get('tipo') == 'limite_diario_app' and META_POR_SESSAO.search(texto_metodo):
        return decisao(
            False, 'escopo_da_meta_incompativel',
            'A meta é de uso total no dia, e a proposta define um limite por sessão.',
        )

    if evento.get('tipo') == 'interrupcoes_estudo' and META_DE_TEMPO.search(texto_metodo):
        return decisao(
            False, 'escopo_da_meta_incompativel',
            'A meta de estudo trata de interrupções. O perfil não definiu esse limite de tempo para o estudo.',
        )

    if not aplicativo_confere(proposta, analise):
        return decisao(
            False, 'aplicativo_incompativel',
            'O aplicativo informado à tool é diferente do aplicativo do alerta.',
        )

    parametros = metodo.parametros
    if isinstance(parametros, ParametrosEnviarNotificacao) and SILENCIAR_AVISOS.match(metodo.acao):
        return decisao(
            False, 'efeito_da_ferramenta_incompativel',
            'A proposta descreve silenciar avisos, mas a ferramenta só envia uma notificação.',
        )
    if isinstance(parametros, ParametrosBloqueio):
        return decisao(
            False, 'consentimento_nao_comprovado',
            'O perfil não comprova autorização para bloquear o aplicativo.',
        )
    if isinstance(parametros, ParametrosLembrete) and not parametros.opcional:
        return decisao(
            False, 'lembrete_obrigatorio',
            'O lembrete de uso precisa ser opcional.',
        )

    if isinstance(parametros, ParametrosNotificacoes) and not parametros.preservar_mensagens_importantes:
        return decisao(
            False, 'mensagens_importantes_desprotegidas',
            'Os parâmetros da tool silenciariam também mensagens importantes.',
        )

    return None


def exige_sessao_prolongada(texto: str) -> bool:
    # Nos chunks da Ação, SITUAÇÃO descreve os fatos que justificariam a estratégia.
    situacao = re.search(r'^SITUAÇÃO:\s*(.*?)^ESTRATÉGIA:', texto, re.MULTILINE | re.DOTALL | re.IGNORECASE)
    if not situacao:
        return False
    premissa = situacao[1].casefold()
    menciona_sessao = re.search(r'\bsess(?:ão|ões)\b', premissa)
    menciona_duracao = re.search(r'\b(?:duração|prolongad[oa]s?|por mais tempo)\b', premissa)
    return bool(menciona_sessao and menciona_duracao)


def indexar_trechos_recuperados(chunks: list[dict]) -> dict[str, str]:
    """Indexa os trechos com texto e identificador válido recuperados pela Ação."""
    trechos = {}
    for chunk in chunks:
        identificador = CHUNK_ID.fullmatch(chunk['id'])
        if identificador and chunk['texto'].strip():
            numero = int(identificador[1])
            trechos[f'{numero:02d}'] = chunk['texto']

    return trechos


class AgenteAnalista:
    """Resume os fatos do diagnóstico e revisa a proposta que volta da Ação."""

    def __init__(self, responder=responder_ollama):
        # Na execução normal usa o Ollama. Os testes podem fornecer respostas simuladas.
        self.responder = responder

    def criar_diagnostico(self, alerta: object) -> dict:
        """Retorna o diagnóstico em `diagnostico.texto`, pronto para o Agente de Ação."""
        resultado = receber_alerta(alerta)
        return self.completar_diagnostico(resultado)

    def completar_diagnostico(
        self, resultado: dict, dados_redes=None, *, confirmar_sinais: Callable[[dict], bool] | None = None,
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
            'fontes_recuperadas': [],
        }
        if confirmar_sinais is None:
            diagnostico.pop('checkins', None)
        uso = contexto['uso_android']
        if base['status'] == 'inconclusivo' and (
            uso['status'] in {'dados_invalidos', 'acesso_negado'} or uso.get('pacotes_conflitantes')
        ):
            return {'status': resultado['status'], 'diagnostico': diagnostico}

        dados = contexto_para_modelo(resultado)
        evidencia = dados['ctbia']
        por_id = {trecho['id']: trecho for trecho in evidencia['trechos']}
        diagnostico.update(
            evidencia_cientifica=evidencia['status'],
            fontes_recuperadas=[referencia_cientifica(trecho) for trecho in por_id.values()],
        )
        if base['status'] == 'inconclusivo':
            # A base técnica contextualiza o evento, mas não substitui uma observação ausente.
            return {'status': resultado['status'], 'diagnostico': diagnostico}

        dados['frase_do_evento'] = FRASES_DO_EVENTO[dados['tipo_evento']]
        dados['previsoes'] = {
            rede: previsao for rede, previsao in previsoes.items() if rede in permitidas
        }
        diagnostico['llm'] = {'status': 'ok'}

        sinais = sinais_para_parecer(base.get('checkins', {}))
        if sinais and confirmar_sinais is not None and confirmar_sinais(sinais):
            dados['sinais_longitudinais_autorrelatados'] = sinais
        try:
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
            diagnostico['texto'] = base['texto'].replace(
                '\nANÁLISE:\n', f'\nANÁLISE:\nSíntese: {sintese}\n\n', 1
            )
            # A ordem das citações fica igual à da resposta, com cada referência uma vez.
            diagnostico['referencias_ctbia'] = [
                {**referencia_cientifica(por_id[referencia]), 'simulado': False}
                for referencia in dict.fromkeys(resposta.ids_ctbia)
            ]

        return {'status': resultado['status'], 'diagnostico': diagnostico}

    def avaliar_sugestao(
        self,
        alerta: object,
        sugestao: object = None,
        *,
        sugestao_markdown: str | None = None,
    ) -> dict:
        """Reavalia o contexto do alerta e devolve uma decisão interna do Analista."""
        resultado = receber_alerta(alerta)
        chunks_mock = []
        if resultado['status'] != 'rejeitado':
            evento = resultado['analise'].get('evento_aplicativo') or {}
            for trecho in ler_json(DADOS / 'ctbia_mock.json')['trechos']:
                if trecho['evento'] == evento.get('tipo'):
                    for numero in trecho['chunks_acao']:
                        chunks_mock.append({'id': f'CHUNK {numero}', 'texto': trecho['texto']})
        return self.avaliar_analise(
            resultado, sugestao, sugestao_markdown=sugestao_markdown, chunks_acao=chunks_mock,
        )

    def avaliar_analise(
        self,
        resultado: dict,
        sugestao: object = None,
        *,
        sugestao_markdown: str | None = None,
        chunks_acao: list[dict] | None = None,
    ) -> dict:
        """Revisa a proposta sobre o mesmo contexto e os trechos recuperados nesta rodada."""
        # Valida o alerta e garante que o diagnóstico recomenda avaliar uma intervenção.
        if resultado['status'] == 'rejeitado':
            return decisao(
                False, 'alerta_invalido', 'O alerta que originou a sugestão é inválido.',
                erros=resultado['erros'],
            )

        if sugestao is None:
            sugestao = sugestao_markdown

        if sugestao is None or (isinstance(sugestao, str) and not sugestao.strip()):
            return decisao(False, 'sugestao_ausente', 'A proposta do Agente de Ação está vazia ou ausente.')

        status_diagnostico = resultado['diagnostico']['status']
        if status_diagnostico != 'confirmado':
            return decisao(
                False, 'diagnostico_sem_indicacao',
                'O diagnóstico não sustenta uma intervenção para este alerta.',
                diagnostico_status=status_diagnostico,
            )

        if not consentimento_ativo(resultado['analise']['contexto']['perfil'], 'consultar_acao'):
            return decisao(False, 'bloqueado_por_consentimento', 'O perfil não autoriza consulta à Ação.')

        dados = contexto_para_modelo(resultado)
        if not dados['perfil'].get('metas'):
            return decisao(False, 'perfil_insuficiente', 'Faltam metas no perfil para avaliar a proposta.')

        # As propostas atuais chegam em JSON. O Markdown atende os exemplos antigos.
        if isinstance(sugestao, str):
            secoes = secoes_sugestao(sugestao)
            if not secoes.get('estratégia recomendada') or not secoes.get('plano de ação'):
                return decisao(
                    False, 'sugestao_incompleta',
                    'A recomendação precisa de uma estratégia e um plano de ação.',
                )

            fundamentacao = secoes.get('fundamentação') or secoes.get('fundamento da recomendação', '')
            citados = {f'{int(numero):02d}' for numero in CHUNK_ID.findall(fundamentacao)}
            dados['sugestao_markdown'] = sugestao
        else:
            try:
                proposta = PropostaAcao.model_validate(sugestao)
            except ValidationError as erro:
                return decisao(
                    False, 'sugestao_invalida',
                    'Confira o método de ação, a tool, seus parâmetros e a justificativa.',
                    erros=erro.errors(include_url=False, include_input=False, include_context=False),
                )

            recusa = conferir_regras_da_proposta(proposta, resultado['analise'])
            if recusa is not None:
                return recusa

            citados = {normalizar_id_chunk(item) for item in proposta.justificativa.evidencias}
            dados['proposta_acao'] = proposta.model_dump(mode='json')

        # Sem recuperação desta rodada não há evidência para aceitar a proposta.
        evidencias = indexar_trechos_recuperados(chunks_acao or [])
        if not citados or not citados.issubset(evidencias):
            return decisao(
                False, 'fundamentacao_insuficiente',
                'A fundamentação precisa citar chunks que possam ser conferidos neste caso.',
                chunks_acao_citados=sorted(citados),
            )

        ids_citados = sorted(citados)
        if dados['tipo_evento'] in {'limite_diario_app', 'interrupcoes_estudo'}:
            if any(exige_sessao_prolongada(evidencias[numero]) for numero in ids_citados):
                return decisao(
                    False, 'fundamentacao_insuficiente',
                    'O trecho pressupõe uma sessão prolongada. O monitor não mediu a duração de uma sessão.',
                    chunks_acao_citados=ids_citados,
                )

        dados['evidencias_recuperadas'] = {id_chunk: evidencias[id_chunk] for id_chunk in ids_citados}

        # O modelo julga o mérito da proposta depois das verificações em Python.
        try:
            revisao = self.responder(SYSTEM_PROMPT_AVALIACAO, dados, Avaliacao)
        except FalhaOllama as erro:
            return decisao(False, 'ollama_indisponivel', str(erro))

        aceita = revisao.pertinente and revisao.fundamentada and revisao.respeita_perfil
        return decisao(
            aceita, 'avaliada', revisao.justificativa,
            criterios=revisao.model_dump(exclude={'justificativa'}),
            chunks_acao_citados=ids_citados,
            referencias_ctbia=[],  # A revisão não declara citações científicas próprias.
        )


def diagnostico_falhou(resultado: dict) -> bool:
    return resultado['status'] == 'rejeitado' or resultado['diagnostico']['llm']['status'] == 'erro'


def imprimir_json(valor, *, saida=None):
    print(json.dumps(valor, ensure_ascii=False, indent=2), file=saida)


def demonstrar_casos(agente: AgenteAnalista, casos: dict, caso_selecionado: str | None) -> int:
    """Roda diagnóstico e revisão lado a lado com o resultado esperado de cada mock."""
    sugestoes = ler_json(DADOS / 'sugestoes_acao_mock.json')
    nomes_dos_casos = [caso_selecionado] if caso_selecionado else list(casos)
    execucoes = []
    falhou = False

    for nome in nomes_dos_casos:
        alerta = casos[nome]['alerta']
        proposta = sugestoes[nome]['proposta']
        esperado = sugestoes[nome]['decisao_esperada']

        diagnostico = agente.criar_diagnostico(alerta)
        avaliacao = agente.avaliar_sugestao(alerta, proposta)
        confere_com_mock = (
            avaliacao['decisao'] == esperado
            and avaliacao['codigo'] != 'ollama_indisponivel'
        )

        execucoes.append({
            'caso': nome,
            **diagnostico,
            'sugestao_acao': proposta,
            'avaliacao': avaliacao,
            'decisao_esperada': esperado,
            'confere_com_mock': confere_com_mock,
        })

        # Continua os outros casos e sinaliza falha pelo código de saída do terminal.
        if diagnostico_falhou(diagnostico) or not confere_com_mock:
            falhou = True

    imprimir_json(execucoes)
    return int(falhou)


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    comandos = parser.add_subparsers(dest='comando', required=True)
    casos = ler_json(DADOS / 'exemplos_diagnostico.json')

    diagnostico = comandos.add_parser('diagnostico', help='Produz o texto que o Agente de Ação recebe.')
    diagnostico.add_argument('--texto', action='store_true', help='Imprime apenas o diagnóstico em texto.')
    avaliacao = comandos.add_parser('avaliar', help='Avalia uma recomendação do Agente de Ação.')
    avaliacao.add_argument('--sugestao', type=Path, help='Arquivo JSON com a proposta do Agente de Ação.')
    for comando in (diagnostico, avaliacao):
        origem = comando.add_mutually_exclusive_group(required=True)
        origem.add_argument('--caso', choices=tuple(casos))
        origem.add_argument('--alerta', type=Path, help='Alerta de demonstração em JSON. Usa fontes simuladas.')

    demo = comandos.add_parser('demo', help='Demonstra a ida e a volta com o Agente de Ação simulado.')
    demo.add_argument('--caso', choices=tuple(casos), help='Quando omitido, executa todos os casos.')
    args = parser.parse_args()
    agente = AgenteAnalista()

    try:
        if args.comando == 'demo':
            return demonstrar_casos(agente, casos, args.caso)

        alerta = ler_json(args.alerta) if args.alerta else casos[args.caso]['alerta']
        if args.comando == 'diagnostico':
            ida = agente.criar_diagnostico(alerta)
            falhou = diagnostico_falhou(ida)
            if args.texto and not falhou:
                print(ida['diagnostico']['texto'])
            else:
                imprimir_json(ida, saida=sys.stderr if args.texto else None)
            return int(falhou)

        if args.sugestao:
            if args.sugestao.suffix.lower() == '.json':
                sugestao = ler_json(args.sugestao)
            else:
                sugestao = args.sugestao.read_text(encoding='utf-8')
        elif args.caso:
            sugestao = ler_json(DADOS / 'sugestoes_acao_mock.json')[args.caso]['proposta']
        else:
            parser.error('--sugestao é obrigatório ao avaliar um --alerta de arquivo.')

        avaliacao = agente.avaliar_sugestao(alerta, sugestao)
        imprimir_json(avaliacao)
        codigos_de_erro = {
            'alerta_invalido',
            'sugestao_ausente',
            'sugestao_invalida',
            'ollama_indisponivel',
        }
        return int(avaliacao['codigo'] in codigos_de_erro)
    except (OSError, ValueError) as erro:
        parser.error(f'Falha ao ler os dados do protótipo: {erro}')


if __name__ == '__main__':
    raise SystemExit(main())
