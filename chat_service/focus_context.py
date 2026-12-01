"""Contrato de leitura do foco: regras numéricas sem depender da interpretação da LLM."""
import unicodedata


def validate_context(context):
    if context is None:
        return None
    if not isinstance(context, dict) or context.get("schemaVersion") != 1:
        raise ValueError("Contexto de foco inválido.")
    for key in ("configuration_saved", "usage_access", "read_error"):
        if type(context.get(key)) is not bool:
            raise ValueError("Estado de foco inválido.")
    def integer(value, maximum=10**15):
        if type(value) is not int or not 0 <= value <= maximum:
            raise ValueError("Número de foco inválido.")
    def config(value):
        if not isinstance(value, dict):
            raise ValueError("Configuração inválida.")
        objective = value.get("objetivo")
        if not isinstance(objective, str) or not objective.strip() or len(objective) > 200:
            raise ValueError("Objetivo inválido.")
        integer(value.get("duracao_minutos"), 240)
        integer(value.get("limite_distracao"), value["duracao_minutos"])
        if value["duracao_minutos"] == 0:
            raise ValueError("Duração inválida.")
    integer(context.get("captured_at_ms"))
    if context.get("configuration") is not None:
        config(context.get("configuration"))
    session = context.get("session")
    if session is not None:
        if not isinstance(session, dict) or session.get("status") not in ("ativo", "encerrado", "interrompido"):
            raise ValueError("Sessão inválida.")
        config(session.get("configuration"))
        for key in ("updated_at_ms", "end_ms", "outside_ms", "event_count"):
            integer(session.get(key))
        if session["outside_ms"] > session["configuration"]["duracao_minutos"] * 60000:
            raise ValueError("Uso excede a duração da sessão.")
    return context


def is_status_question(text):
    # Rota curta e explícita. As demais mensagens continuam sendo respondidas pela LLM.
    text = ''.join(c for c in unicodedata.normalize('NFD', text.lower()) if not unicodedata.combining(c))
    text = ' '.join(text.strip(' ?!.\n').split())
    return text in {"como estou", "como eu estou", "como esta meu foco", "como esta minha sessao",
                    "estou dentro", "estou dentro do limite", "como estou indo", "qual meu objetivo"}


def focus_summary(context):
    """Não transforma falta de dados ou relatório antigo em 'você está dentro'."""
    context = validate_context(context)
    if context is None:
        return ("Ainda não recebi seu objetivo e o resumo da sessão do aplicativo. "
                "Confira se o app e a ponte estão atualizados e envie a pergunta novamente.")
    if context.get("configuration") is None:
        return "A configuração de foco não chegou nesta mensagem. Confira a configuração no app; não consigo avaliar seu objetivo sem ela."
    config = context["configuration"]
    intro = f"Seu objetivo é {config['objetivo']}, por {config['duracao_minutos']} minutos. "
    if context["read_error"]:
        return intro + "Há uma falha de leitura no app; não consigo avaliar seu uso atual. Confira a sessão no cartão de foco."
    if not context["usage_access"]:
        return intro + "O acesso ao uso está desautorizado ou indisponível. Autorize no app antes de iniciar o monitor. Não tenho dados atuais para avaliar o limite."
    session = context.get("session")
    if session is None:
        return intro + "Nenhuma sessão foi iniciada. Toque em Salvar e iniciar monitor para acompanhar o uso; por enquanto não posso dizer se você está dentro do limite."
    sc = session["configuration"]
    prefix = intro + (f"O resumo disponível pertence à sessão de {sc['objetivo']}. " if sc != config else "")
    if session["status"] != "ativo":
        return prefix + f"A última sessão está {session['status']}; não há acompanhamento ativo confirmado. Inicie uma nova sessão para avaliar seu uso atual."
    age = context["captured_at_ms"] - session["updated_at_ms"]
    if age < 0 or age > 45000 or context["captured_at_ms"] >= session["end_ms"]:
        return prefix + "O resumo está desatualizado ou a sessão atingiu o fim previsto. Confira o monitor; não posso afirmar sua situação atual."
    if session["event_count"] == 0:
        return prefix + "O monitor está ativo, mas ainda não observou eventos suficientes. Não posso concluir que você está dentro do limite só porque o total está zerado."
    seconds = session["outside_ms"] // 1000
    exceeded = session["outside_ms"] > sc["limite_distracao"] * 60000
    verdict = "ultrapassou o limite" if exceeded else "está dentro do limite observado"
    return (prefix + f"Na última leitura, você acumulou {seconds // 60} min {seconds % 60} s fora dos apps permitidos, "
            f"de um limite de {sc['limite_distracao']} min: {verdict}. "
            "É uma estimativa de uso, não uma medida de atenção ou aprendizado. " +
            ("Quer pensar em um passo para retomar o estudo?" if exceeded else "Qual parte do seu objetivo você quer trabalhar agora?"))
