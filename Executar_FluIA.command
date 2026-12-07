#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"

PY="$PWD/.venv/bin/python"
OLLAMA="$PWD/.runtime/Ollama.app/Contents/Resources/ollama"
if [ ! -x "$OLLAMA" ]; then OLLAMA="$(command -v ollama || true)"; fi
if [ ! -x "$PY" ]; then
  echo 'Crie o ambiente Python seguindo o README antes de executar.'
  exit 1
fi

pid=''
parar_ollama_local() {
  if [ -n "$pid" ]; then kill "$pid" 2>/dev/null || true; fi
}
trap parar_ollama_local EXIT
export OLLAMA_HOST=127.0.0.1:11434 OLLAMA_NO_CLOUD=1
if ! curl -fsS --max-time 2 http://127.0.0.1:11434/api/tags >/dev/null 2>&1; then
  if [ -z "$OLLAMA" ]; then echo 'Ollama não encontrado. Veja o README.'; exit 1; fi
  mkdir -p .runtime
  if [ "$OLLAMA" = "$PWD/.runtime/Ollama.app/Contents/Resources/ollama" ]; then
    export OLLAMA_MODELS="$PWD/.runtime/modelos-ollama"
  fi
  "$OLLAMA" serve >.runtime/ollama.log 2>&1 &
  pid=$!
  for _ in {1..30}; do
    if curl -fsS --max-time 2 http://127.0.0.1:11434/api/tags >/dev/null 2>&1; then break; fi
    sleep 1
  done
  if ! curl -fsS --max-time 2 http://127.0.0.1:11434/api/tags >/dev/null 2>&1; then
    echo 'O Ollama não iniciou. Confira .runtime/ollama.log.'
    exit 1
  fi
fi

if [ "$#" -eq 0 ]; then set -- --menu; fi
"$PY" simples_langchain/demo_integracao.py "$@"
