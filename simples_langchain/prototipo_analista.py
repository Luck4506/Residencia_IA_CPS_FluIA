
"""Diagnostica alertas e revisa as propostas do Agente de Ação."""

import argparse
import json
import re
import sys
from pathlib import Path
from typing import Annotated

from pydantic import BaseModel, ConfigDict, StringConstraints, ValidationError

from analista import receber_alerta
from analista_ollama import FalhaOllama, responder_ollama
from contrato_acao import ParametrosNotificacoes, PropostaAcao
from prompts_analista import SYSTEM_PROMPT_AVALIACAO, SYSTEM_PROMPT_DIAGNOSTICO


DADOS = Path(__file__).with_name('dados_analista')
TextoCurto = Annotated[str, StringConstraints(strip_whitespace=True, min_length=1, max_length=500)]
CABECALHOS_MD = re.compile(r'^ {0,3}#{1,6}[ \t]+(.+?)[ \t]*#*[ \t]*$', re.MULTILINE)
CHUNK_ID = re.compile(r'\bchunk[ \t_-]+([0-9]{1,3})\b', re.IGNORECASE)
META_POR_SESSAO = re.compile(r'\b(?:limite|meta)\s+(?:de|por)\s+sess[aã]o\b', re.IGNORECASE)


class Sintese(BaseModel):
    """Formato da resposta do Ollama ao resumir um diagnóstico."""

    model_config = ConfigDict(strict=True, extra='forbid')

    sintese: TextoCurto
    ids_ctbia: list[str]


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
    artigo = ler_json(DADOS / 'ctbia_mock.json')

    # O modelo recebe trechos sobre o evento e um perfil sem o identificador do usuário.
    trechos_do_evento = [
        trecho for trecho in artigo['trechos']
        if trecho['evento'] == evento.get('tipo')
    ]
    return {
        'diagnostico': resultado['diagnostico'],
        'perfil': {chave: valor for chave, valor in perfil.items() if chave != 'usuario_id'},
        'ctbia': {**artigo, 'trechos': trechos_do_evento},
    }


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
    if metodo.acao.casefold() == 'null':
        return decisao(
            False, 'sugestao_invalida',
            'A proposta trouxe uma ferramenta, mas não descreveu a ação correspondente.',
        )

    evento = analise.get('evento_aplicativo') or {}
    if evento.get('tipo') == 'limite_diario_app' and META_POR_SESSAO.search(metodo.acao):
        return decisao(
            False, 'escopo_da_meta_incompativel',
            'A meta é de uso total no dia, e a proposta define um limite por sessão.',
        )

    if not aplicativo_confere(proposta, analise):
        return decisao(
            False, 'aplicativo_incompativel',
            'O aplicativo informado à tool é diferente do aplicativo do alerta.',
        )

    parametros = metodo.parametros
    if isinstance(parametros, ParametrosNotificacoes) and not parametros.preservar_mensagens_importantes:
        return decisao(
            False, 'mensagens_importantes_desprotegidas',
            'Os parâmetros da tool silenciariam também mensagens importantes.',
        )

    return None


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

    def avaliar_contexto_real(self, fatos: dict, proposta: dict, chunks: list[dict]) -> dict:
        """Revisa cards do app sem ler perfis ou CTBIA simulados da demonstração.

        O consumidor valida autenticação, consentimento e atualidade antes daqui.
        O mesmo contrato pode usar Ollama ou o adaptador Gemini do backend.
        """
        raiz = str(Path(__file__).resolve().parents[1])
        if raiz not in sys.path:
            sys.path.insert(0, raiz)
        from rag_agente_acao.agente.revisao_semantica import revisar_contexto_real

        def responder(prompt, dados, schema):
            # Mantém a validação Pydantic e o transporte já usados pelo Analista.
            return self.responder(prompt, dados, Avaliacao).model_dump()

        return revisar_contexto_real(fatos, proposta, chunks, responder=responder)

    def criar_diagnostico(self, alerta: object) -> dict:
        """Retorna o diagnóstico em `diagnostico.texto`, pronto para o Agente de Ação."""
        resultado = receber_alerta(alerta)
        return self.completar_diagnostico(resultado)

    def completar_diagnostico(self, resultado: dict) -> dict:
        """Acrescenta a síntese ao diagnóstico calculado sobre a análise já iniciada."""
        if resultado['status'] == 'rejeitado':
            return resultado

        base = resultado['diagnostico']
        dados = contexto_para_modelo(resultado)
        artigo = dados['ctbia']
        ids_disponiveis = {trecho['id'] for trecho in artigo['trechos']}
        diagnostico = {**base, 'llm': {'status': 'ok'}, 'referencias_ctbia': []}

        try:
            resposta = self.responder(SYSTEM_PROMPT_DIAGNOSTICO, dados, Sintese)
            if not set(resposta.ids_ctbia).issubset(ids_disponiveis):
                raise FalhaOllama('A síntese citou IDs CTBIA que não estavam disponíveis.')
        except FalhaOllama as erro:
            # Mesmo sem a síntese, o resultado mantém os fatos calculados em Python.
            diagnostico['llm'] = {'status': 'erro', 'mensagem': str(erro)}
        else:
            sintese = ' '.join(resposta.sintese.split())
            diagnostico['texto'] = base['texto'].replace(
                '\nANÁLISE:\n', f'\nANÁLISE:\nSíntese: {sintese}\n\n', 1
            )
            # A ordem das citações fica igual à da resposta, com cada referência uma vez.
            diagnostico['referencias_ctbia'] = [
                {'id': referencia, 'fonte': artigo['fonte'], 'simulado': artigo['simulado']}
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
        return self.avaliar_analise(resultado, sugestao, sugestao_markdown=sugestao_markdown)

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

        artigo = dados['ctbia']
        if chunks_acao is None:
            # O Analista isolado confere as citações usando o mock do artigo.
            evidencias = None
            ids_disponiveis = {
                id_chunk
                for trecho in artigo['trechos']
                for id_chunk in trecho['chunks_acao']
            }
        else:
            # No fluxo integrado, só valem trechos devolvidos pela consulta desta rodada.
            evidencias = indexar_trechos_recuperados(chunks_acao)
            ids_disponiveis = evidencias.keys()

        if not citados or not citados.issubset(ids_disponiveis):
            return decisao(
                False, 'fundamentacao_insuficiente',
                'A fundamentação precisa citar chunks que possam ser conferidos neste caso.',
                chunks_acao_citados=sorted(citados),
            )

        ids_citados = sorted(citados)
        if evidencias is not None:
            dados['evidencias_recuperadas'] = {
                id_chunk: evidencias[id_chunk] for id_chunk in ids_citados
            }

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
            referencias_ctbia=[
                {'id': trecho['id'], 'fonte': artigo['fonte'], 'simulado': artigo['simulado']}
                for trecho in artigo['trechos'] if citados.intersection(trecho['chunks_acao'])
            ],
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
        origem.add_argument('--alerta', type=Path, help='Arquivo JSON com um alerta no contrato do Analista.')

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
