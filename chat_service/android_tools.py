"""Cliente das ferramentas REAIS do Android via adb forward e token da tela técnica.

É independente do Ollama/RAG. O agente externo pode usar as funções abaixo em
substituição aos mocks de Agente_Acao@0832d05. Não executa nada ao importar.
"""
import json
import os
from urllib.request import Request, urlopen

TOOLS = {"enviar_notificacao", "consultar_tarefas", "consultar_historico"}


def executar_ferramenta(nome, parametros):
    """Retorna o envelope sucesso/resultado/erro do contrato do agente de ação."""
    if nome not in TOOLS or not isinstance(parametros, dict):
        return {"sucesso": False, "resultado": None, "erro": "Ferramenta ou parâmetros inválidos."}
    token = os.environ.get("FLUIA_ANDROID_TOOLS_TOKEN", "").strip()
    if not token:
        return {"sucesso": False, "resultado": None, "erro": "Defina FLUIA_ANDROID_TOOLS_TOKEN com o token da tela técnica."}
    data = json.dumps({"nome": nome, "parametros": parametros}).encode()
    request = Request("http://127.0.0.1:8766/tools/execute", data=data,
                      headers={"Content-Type": "application/json", "Authorization": "Bearer " + token})
    try:
        # Limita a espera para caber, junto da inferência, no timeout do chat.
        with urlopen(request, timeout=15) as response:
            return json.load(response)
    except Exception:
        # Sem fallback para mocks: erro de conexão jamais equivale a ação executada.
        return {"sucesso": False, "resultado": None,
                "erro": "Falha na ponte Android. Confira ativação, token, adb forward e permissões no app. Não repita notificações automaticamente."}


def _call(nome, **parametros):
    result = executar_ferramenta(nome, parametros)
    if not result.get("sucesso"):
        raise RuntimeError(result.get("erro", "Falha no Android"))
    return result["resultado"]


def enviar_notificacao(mensagem, prioridade="media", aplicativo=None):
    return _call("enviar_notificacao", mensagem=mensagem, prioridade=prioridade, aplicativo=aplicativo)


def consultar_tarefas(categoria="todas"):
    return _call("consultar_tarefas", categoria=categoria)


def consultar_historico(aplicativo, dias=7):
    return _call("consultar_historico", aplicativo=aplicativo, dias=dias)
