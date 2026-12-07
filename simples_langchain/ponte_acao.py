"""Adapta o diagnóstico e a proposta sem chamar o executor de ferramentas da Ação."""

from contextlib import redirect_stdout
import json
import os
from pathlib import Path
import shutil
import subprocess
import sys
from tempfile import TemporaryDirectory

from checkins_analista import formatar_sinais_para_acao
from historico_monitor import texto_recorrencia
from perfis_analista import limite_diario_unico, metas_do_evento


RAIZ_ACAO = Path(__file__).resolve().parents[1] / 'rag_agente_acao'


def montar_entrada_acao(
    analise: dict, diagnostico_id: str, texto: str, *, avaliado_em: str,
    sinais_checkins: dict | None = None, dias_recorrencia_monitor: int | None = None,
) -> dict:
    if sinais_checkins:
        texto = f"{texto}\n\n{formatar_sinais_para_acao(sinais_checkins)}"
    if dias_recorrencia_monitor is not None:
        texto = f"{texto}\n\n{texto_recorrencia(dias_recorrencia_monitor)}"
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
        limite = limite_diario_unico(perfil, pacote)
        if limite is not None:
            evento['limite_diario_minutos'] = limite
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
        'objetivos_usuario': [meta['descricao'] for meta in metas_do_evento(perfil, evento)],
        'restricoes': [
            *perfil.get('preferencias', []),
            *(limite['descricao'] for limite in perfil.get('limitacoes', [])),
        ],
    }


def propor_com_rag(entrada: dict) -> tuple[dict | None, list[dict], str]:
    """Usa a recuperação e a decisão publicadas, delegando a revisão ao Analista."""
    # O SDK da Ação escolhe o endereço do Ollama ao ser importado.
    # Um processo separado fixa o destino sem mudar a configuração de outros chamadores.
    ambiente = {
        **os.environ,
        'OLLAMA_HOST': 'http://127.0.0.1:11434',
        'NO_PROXY': '*',
        'no_proxy': '*',
        'HF_HUB_OFFLINE': '1',
        'HF_HUB_DISABLE_TELEMETRY': '1',
        'TRANSFORMERS_OFFLINE': '1',
        'ANONYMIZED_TELEMETRY': 'False',
        'PYTHONDONTWRITEBYTECODE': '1',
    }
    raiz = Path(os.getenv('FLUIA_ACAO_DIR') or RAIZ_ACAO)
    runtime = RAIZ_ACAO.parent / '.runtime'
    runtime.mkdir(exist_ok=True)
    with TemporaryDirectory(dir=runtime, prefix='consulta-acao-') as pasta:
        # Chroma pode escrever mesmo em consultas. Apenas o índice precisa de uma cópia.
        indice = Path(pasta) / 'indice'
        shutil.copytree(raiz / 'data' / 'base_conhecimento', indice)
        processo = subprocess.run(
            [sys.executable, __file__, str(raiz.resolve()), str(indice)],
            input=json.dumps(entrada), stdout=subprocess.PIPE, text=True,
            env=ambiente, check=True, timeout=240,
        )
    proposta, evidencias, justificativa = json.loads(processo.stdout)
    return proposta, evidencias, justificativa


def consultar_no_processo(entrada: dict, raiz: str, indice: Path) -> tuple:
    from analista_ollama import Client, OLLAMA_LOCAL, conferir_pesos_locais

    modelo = os.getenv('OLLAMA_MODEL') or 'qwen2.5:3b'
    with Client(host=OLLAMA_LOCAL, trust_env=False) as cliente:
        conferir_pesos_locais(cliente, modelo)

    sys.path.insert(0, raiz)
    from agente.decisor import MotorDecisao
    from agente.modelos import DiagnosticoEntrada
    from agente.recuperador import RecuperadorAgente
    from util import busca_semantica

    busca_semantica.DB_DIR = indice
    diagnostico = DiagnosticoEntrada.from_dict(entrada)
    recuperador = RecuperadorAgente()
    chunks = recuperador.recuperar(diagnostico)
    motor = MotorDecisao(modelo_llm=modelo)
    decisao = motor.decidir(diagnostico, chunks, chunks_formatados_texto=recuperador.formatar_para_prompt(chunks))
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


if __name__ == '__main__':
    with redirect_stdout(sys.stderr):
        resultado = consultar_no_processo(json.load(sys.stdin), sys.argv[1], Path(sys.argv[2]))
    print(json.dumps(resultado, ensure_ascii=False))
