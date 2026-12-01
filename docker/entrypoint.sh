#!/bin/sh
# Start Ollama inside the container, wait for it, pull required models, then run the app.
set -e

OLLAMA_BASE_URL="${OLLAMA_BASE_URL:-http://localhost:11434}"
OLLAMA_CHAT_MODEL="${OLLAMA_CHAT_MODEL:-llama3.2}"
OLLAMA_EMBED_MODEL="${OLLAMA_EMBED_MODEL:-nomic-embed-text}"
VAULT_PATH="${VAULT_PATH:-/vault}"

mkdir -p "${OLLAMA_MODELS:-/root/.ollama/models}"
mkdir -p "${VAULT_PATH}" 2>/dev/null || true

echo "[entrypoint] starting ollama..."
ollama serve &

echo "[entrypoint] waiting for ollama at ${OLLAMA_BASE_URL}..."
i=0
until curl -fsS "${OLLAMA_BASE_URL}/api/version" >/dev/null 2>&1; do
    i=$((i + 1))
    if [ "$i" -gt 60 ]; then
        echo "[entrypoint] ERROR: ollama did not become ready in time" >&2
        exit 1
    fi
    sleep 1
done
echo "[entrypoint] ollama is ready"

# Pull models (no-op if already present; skipped if external Ollama hosts them)
if [ -n "${OLLAMA_CHAT_MODEL}" ]; then
    echo "[entrypoint] ensuring chat model: ${OLLAMA_CHAT_MODEL}"
    ollama pull "${OLLAMA_CHAT_MODEL}" || echo "[entrypoint] WARN: could not pull ${OLLAMA_CHAT_MODEL}" >&2
fi
if [ -n "${OLLAMA_EMBED_MODEL}" ]; then
    echo "[entrypoint] ensuring embedding model: ${OLLAMA_EMBED_MODEL}"
    ollama pull "${OLLAMA_EMBED_MODEL}" || echo "[entrypoint] WARN: could not pull ${OLLAMA_EMBED_MODEL}" >&2
fi

echo "[entrypoint] starting Momentum Knowledge Base on port ${SERVER_PORT:-8080}"
echo "[entrypoint] vault: ${VAULT_PATH}"
exec java -jar /app/app.jar
