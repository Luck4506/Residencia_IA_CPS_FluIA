"""Adapta o diagnóstico e a proposta sem chamar o executor de ferramentas da Ação."""

import os
from pathlib import Path
import sys


RAIZ_ACAO = Path(__file__).resolve().parents[1] / 'rag_agente_acao'


def montar_entrada_acao(analise: dict, diagnostico_id: str, texto: str, *, avaliado_em: str) -> dict:
    contexto = analise['contexto']
    perfil = contexto['perfil'].get('dados', {})
    evento = analise.get('evento_aplicativo') or {}
    pacote = evento.get('pacote')
    app = next(
        (app for app in contexto['uso_android'].get('aplicativos', []) if app['pacote'] == pacote),
        None,
    )
    if app:
        evento = {**evento, 'aplicativo': app['nome'], 'tempo_primeiro_plano_ms': app['duracao_ms']}
    if evento.get('tipo') == 'limite_diario_app':
        limites = {
            meta['limite_diario_minutos'] for meta in perfil.get('metas', [])
            if pacote in meta['aplicativos'] and meta['limite_diario_minutos'] is not None
        }
        if len(limites) == 1:
            evento['limite_diario_minutos'] = limites.pop()
            evento['escopo_da_meta'] = 'Uso total acumulado no dia, independentemente da duração de cada sessão.'
    return {
        'diagnostico_id': diagnostico_id,
        'diagnostico': texto,
        'evento_detectado': {
            **evento,
            'periodo_uso': analise['periodo_uso'],
            'avaliado_em': avaliado_em,
            'horario_de_silencio_ativo': False,
        },
        'objetivos_usuario': [meta['descricao'] for meta in perfil.get('metas', [])],
        'restricoes': [
            *perfil.get('preferencias', []),
            *(limite['descricao'] for limite in perfil.get('limitacoes', [])),
        ],
    }


def propor_com_rag(entrada: dict) -> tuple[dict | None, list[dict], str]:
    """Usa a recuperação e a decisão publicadas, delegando a revisão ao Analista."""
    raiz = str(RAIZ_ACAO)
    sys.path.insert(0, raiz)
    try:
        from agente.decisor import MotorDecisao
        from agente.modelos import DiagnosticoEntrada
        from agente.recuperador import RecuperadorAgente

        diagnostico = DiagnosticoEntrada.from_dict(entrada)
        recuperador = RecuperadorAgente()
        chunks = recuperador.recuperar(diagnostico)
        motor = MotorDecisao(modelo_llm=os.getenv('OLLAMA_MODEL') or 'qwen2.5:3b')
        decisao = motor.decidir(diagnostico, chunks, chunks_formatados_texto=recuperador.formatar_para_prompt(chunks))
    finally:
        sys.path.remove(raiz)

    evidencias = [{'id': chunk.id, 'texto': chunk.texto} for chunk in chunks]
    return montar_proposta(decisao), evidencias, decisao.justificativa


def montar_proposta(decisao) -> dict | None:
    ferramenta = decisao.ferramenta_solicitada
    if ferramenta is None or (isinstance(ferramenta, str) and ferramenta.strip().casefold() in {'', 'null'}):
        return None
    return {
        'metodo_acao': {
            'acao': decisao.estrategia_selecionada,
            'tool': ferramenta,
            'parametros': decisao.parametros_ferramenta,
        },
        'justificativa': {
            'motivo': decisao.justificativa,
            'evidencias': [decisao.chunk_referencia] if decisao.chunk_referencia else [],
        },
    }
