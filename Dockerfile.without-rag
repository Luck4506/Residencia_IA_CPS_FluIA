# Primeira homologação de transporte/Gemini, explicitamente SEM RAG.
# Não representa o MVP completo: não instala Torch, Chroma ou pesos.
FROM python:3.14-slim
WORKDIR /app
ENV PYTHONDONTWRITEBYTECODE=1 PYTHONUNBUFFERED=1 HOST=0.0.0.0 FLUIA_LLM_PROVIDER=gemini
COPY chat_service/server.py chat_service/focus_context.py chat_service/gemini_client.py chat_service/firebase_auth.py ./chat_service/
USER 10001:10001
CMD ["python", "chat_service/server.py", "--without-rag"]
