# RAG hospedado leve: pack Gemini + BM25/RRF, sem Torch/Chroma no runtime.
# Rollback de transporte puro: Dockerfile.without-rag
FROM python:3.14-slim
WORKDIR /app
ENV PYTHONDONTWRITEBYTECODE=1 \
    PYTHONUNBUFFERED=1 \
    HOST=0.0.0.0 \
    FLUIA_LLM_PROVIDER=gemini \
    FLUIA_RETRIEVAL_BACKEND=hosted
COPY chat_service/requirements-hosted.txt ./chat_service/
RUN pip install --no-cache-dir -r chat_service/requirements-hosted.txt
COPY chat_service/server.py \
     chat_service/focus_context.py \
     chat_service/analyst_input.py \
     chat_service/gemini_client.py \
     chat_service/ops_log.py \
     chat_service/firebase_auth.py \
     chat_service/recommendations_contract.py \
     chat_service/recommendations_pipeline.py \
     chat_service/rag_agent.py \
     chat_service/android_tools.py \
     ./chat_service/
COPY agente_acao ./agente_acao
USER 10001:10001
CMD ["python", "chat_service/server.py"]
