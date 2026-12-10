"""Adapta o diagnóstico e a proposta sem chamar o executor de ferramentas da Ação."""

from contextlib import redirect_stdout
import json
import os
from pathlib import Path
import shutil
import subprocess
import sys
from tempfile import TemporaryDirectory

from agente_analista.perfil.checkins import formatar_sinais_para_acao
from agente_analista.perfil.historico import texto_recorrencia
from agente_analista.perfil.contrato import FINALIDADE_MONITOR, contexto_declarado, limite_diario_unico, metas_do_evento


from agente_acao.rag.caminhos import localizar_indice_local


RAIZ_ACAO = Path(__file__).resolve().parent


def montar_entrada_acao(
    analise: dict, diagnostico_id: str, texto: str, *, avaliado_em: str,
    sinais_checkins: dict | None = None, dias_recorrencia_monitor: int | None = None,
    medicoes_anteriores: dict | None = None,
) -> dict:
    contexto = analise['contexto']
    perfil = contexto['perfil'].get('dados', {})
    evento = analise.get('evento_aplicativo') or {}
    if analise['script_origem'] == 'monitor_foco':
        evento = {'tipo': 'monitor_foco', **analise['indicadores']}
    pacote = evento.get('pacote')
    app = next(
        (app for app in contexto['uso_android'].get('aplicativos', []) if app['pacote'] == pacote),
        None,
    )
    if app:
        evento = {**evento, 'aplicativo': app['nome'], 'tempo_primeiro_plano_ms': app['duracao_ms']}

    if evento.get('tipo') == 'resumo_uso_janela':
        texto = (
            'O Analista indicou avaliar uma orientação opcional sobre o uso observado do aplicativo. '
            'A cobertura da estimativa é desconhecida e a finalidade desta janela não foi observada.'
        )
        declaracoes = contexto_declarado(perfil, {'aplicativos': [app] if app else []})
        declaracoes.pop('horario_habitual_dormir_declarado')
        evento = {
            **evento, 'contexto_declarado': declaracoes, 'cobertura': 'desconhecida',
            **{campo: app[campo] for campo in ('maior_continuo_ms', 'trechos_observados', 'em_curso_no_fim') if app},
        }
        if medicoes_anteriores:
            diario = medicoes_anteriores['acumulado_do_dia']
            evento['resumo_dias_anteriores_autorizado'] = [
                {**dia, 'apps': {pacote: dia['apps'][pacote]} if pacote in dia['apps'] else {}}
                for dia in medicoes_anteriores['dias_anteriores']
            ]
            evento['acumulado_estimado_inclui_janela_atual'] = {
                **diario, 'apps': {pacote: diario['apps'][pacote]} if pacote in diario['apps'] else {},
            }
    if evento.get('tipo') == 'limite_diario_app':
        limite = limite_diario_unico(perfil, pacote)
        if limite is not None:
            evento['limite_diario_minutos'] = limite
            evento['escopo_da_meta'] = 'Uso total acumulado no dia, independentemente da duração de cada sessão.'

    if sinais_checkins:
        texto = f"{texto}\n\n{formatar_sinais_para_acao(sinais_checkins)}"
    if dias_recorrencia_monitor is not None:
        texto = f"{texto}\n\n{texto_recorrencia(dias_recorrencia_monitor)}"

    return {
        'diagnostico_id': diagnostico_id,
        'diagnostico': texto,
        'evento_detectado': {
            **evento,
            'periodo_uso': analise['periodo_uso'],
            'avaliado_em': avaliado_em,
            'horario_de_silencio_ativo': False,
        },
        'objetivos_usuario': (
            [FINALIDADE_MONITOR] if evento.get('tipo') == 'resumo_uso_janela'
            else [meta['descricao'] for meta in metas_do_evento(perfil, evento)]
        ),
        'restricoes': [
            *perfil.get('preferencias', []),
            *(limite['descricao'] for limite in perfil.get('limitacoes', [])),
        ],
    }


def propor_com_rag(entrada: dict, *, orientacao: bool = True) -> tuple[dict | None, list[dict], str]:
    """Usa a recuperação e a decisão publicadas, delegando a revisão ao Analista."""
    # O SDK da Ação escolhe o endereço do Ollama ao ser importado.
    # Um processo separado fixa o destino sem mudar a configuração de outros chamadores.
    from agente_analista.ollama_local import endereco_ollama_local

    ambiente = {
        **os.environ,
        'OLLAMA_HOST': endereco_ollama_local(),
        'NO_PROXY': '*',
        'no_proxy': '*',
        'HF_HUB_OFFLINE': '1',
        'HF_HUB_DISABLE_TELEMETRY': '1',
        'TRANSFORMERS_OFFLINE': '1',
        'ANONYMIZED_TELEMETRY': 'False',
        'PYTHONDONTWRITEBYTECODE': '1',
    }
    raiz = RAIZ_ACAO
    with TemporaryDirectory(prefix='fluia-consulta-acao-') as pasta:
        # Chroma pode escrever mesmo em consultas. Apenas o índice precisa de uma cópia.
        indice = Path(pasta) / 'indice'
        shutil.copytree(localizar_indice_local(), indice)
        comando = [sys.executable, '-m', 'agente_acao.integracao_analista', str(raiz), str(indice)]
        if orientacao:
            comando.append('--orientacao')
        processo = subprocess.run(
            comando,
            input=json.dumps(entrada), capture_output=True, text=True,
            env=ambiente, cwd=raiz.parent, check=True, timeout=240,
        )
    proposta, evidencias, justificativa = json.loads(processo.stdout)
    return proposta, evidencias, justificativa


def consulta_tecnica_do_card(tipo: str | None):
    from agente_acao.modelos import DiagnosticoEntrada

    consultas = {
        'monitor_foco': (
            'Retomada voluntária de uma atividade escolhida após distração observada durante sessão de foco. '
            'Autocontrole, adiar impulso, registrar intenção, pausa e retorno à tarefa sem bloquear apps.'
        ),
        'resumo_uso_janela': (
            'Automonitoramento e reflexão voluntária sobre tempo de uso observado '
            'em primeiro plano, sem meta declarada, com preservação de comunicações importantes.'
        ),
        'limite_diario_app': 'Uso acumulado de aplicativo acima da meta diária de tempo definida para ele.',
        'interrupcoes_estudo': (
            'O monitor registrou retomadas observadas durante o período escolhido para estudo. '
            'Houve acessos recorrentes durante o estudo, em conflito com a meta de evitar interrupções.'
        ),
    }
    texto = consultas.get(tipo)
    if texto is None:
        return None
    return DiagnosticoEntrada(diagnostico_id='', diagnostico=texto)


def consultar_no_processo(entrada: dict, raiz: str, indice: Path, *, orientacao: bool = False) -> tuple:
    # A assinatura mantém raiz para chamadas antigas do worker. Os imports usam o pacote.
    from agente_analista.ollama_local import Client, conferir_pesos_locais, endereco_ollama_local

    modelo = os.getenv('OLLAMA_MODEL') or 'qwen2.5:3b'
    with Client(host=endereco_ollama_local(), trust_env=False) as cliente:
        conferir_pesos_locais(cliente, modelo)

    from agente_acao.decisor import MotorDecisao
    from agente_acao.modelos import DiagnosticoEntrada
    from agente_acao.rag.recuperador import RecuperadorAgente
    from agente_acao.rag import busca_semantica

    busca_semantica.DB_DIR = indice
    diagnostico = DiagnosticoEntrada.from_dict(entrada)
    consulta = diagnostico
    if orientacao:
        # O índice só precisa do contexto técnico. O gerador e o revisor recebem os fatos autorizados.
        consulta = consulta_tecnica_do_card(diagnostico.evento_detectado.get('tipo'))
        if consulta is None:
            return None, [], 'A ocorrência não tem uma consulta de orientação aplicável.'

    recuperador = RecuperadorAgente()
    chunks = recuperador.recuperar(consulta)
    evidencias = [{'id': chunk.id, 'texto': chunk.texto} for chunk in chunks]
    if orientacao:
        from agente_acao.orientacoes import gerar_orientacao_local

        if not evidencias:
            return None, evidencias, 'A RAG da Ação não recuperou trechos nesta rodada.'
        card = gerar_orientacao_local(diagnostico, evidencias)
        if not card.texto:
            return None, evidencias, 'A Ação não encontrou uma orientação sustentada pelos trechos.'
        return {'orientacao': card.model_dump()}, evidencias, ''

    motor = MotorDecisao(modelo_llm=modelo)
    decisao = motor.decidir(diagnostico, chunks, chunks_formatados_texto=recuperador.formatar_para_prompt(chunks))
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


def main() -> None:
    with redirect_stdout(sys.stderr):
        resultado = consultar_no_processo(
            json.load(sys.stdin), sys.argv[1], Path(sys.argv[2]), orientacao='--orientacao' in sys.argv[3:],
        )
    print(json.dumps(resultado, ensure_ascii=False))


if __name__ == '__main__':
    main()
