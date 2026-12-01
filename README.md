# Momentum — Obsidian Knowledge Base (Spring AI + Ollama)

A self-contained **RAG (retrieval-augmented generation) knowledge base** that turns an
[Obsidian](https://obsidian.md) vault into a queryable chatbot.

- **Backend:** Spring Boot 4 + [Spring AI](https://spring.io/projects/spring-ai) 2.x
- **LLM & embeddings:** [Ollama](https://ollama.com) (local, no API keys)
- **Vector store:** Spring AI `SimpleVectorStore` (in-memory, no external database)
- **Frontend:** a simple, modern single-page chat UI (no build step)
- **Packaging:** one Docker image — app + Ollama in a single container

Ask a question in the chat UI; the app retrieves the most relevant notes/chunks from
your vault, stuffs them into the prompt, and asks the local model to answer **grounded
in your notes**, showing the sources it used.

---

## Quick start (Docker — everything in one container)

```bash
# 1. point at your Obsidian vault (or drop notes in ./vault)
mkdir -p vault

# 2. build & run
docker compose up --build

# 3. open
open http://localhost:8080
```

The container starts Ollama, pulls the required models on first run
(`llama3.2` + `nomic-embed-text`), indexes your vault, and serves the app on `:8080`.
Models are cached in a named volume (`ollama-data`); the vault is mounted read-only.

### Plain `docker` (no compose)

```bash
docker build -t momentum-knowledge-base .

docker run -p 8080:8080 \
  -v /path/to/your/ObsidianVault:/vault:ro \
  -v ollama-data:/root/.ollama \
  momentum-knowledge-base
```

---

## Configuration

All settings are environment variables (with defaults shown):

| Variable | Default | Purpose |
|---|---|---|
| `VAULT_PATH` | `/vault` (`./vault` in local dev) | Obsidian vault directory (scanned recursively for `*.md`) |
| `OLLAMA_BASE_URL` | `http://localhost:11434` | Ollama server URL (set to an external Ollama to skip the bundled one) |
| `OLLAMA_CHAT_MODEL` | `llama3.2` | Chat/LLM model (Ollama) |
| `OLLAMA_EMBED_MODEL` | `nomic-embed-text` | Embedding model (Ollama) |
| `SERVER_PORT` | `8080` | HTTP port |

RAG tuning (Spring properties; also settable via env, e.g. `KNOWLEDGE_TOP_K`):

- `knowledge.chunk-size` (default `800`) — token size of each chunk
- `knowledge.chunk-overlap` (default `100`)
- `knowledge.top-k` (default `4`) — chunks retrieved per question
- `knowledge.similarity-threshold` (default `0.0`)
- `knowledge.ingest-on-startup` (default `true`)

Prefer a different model? `OLLAMA_CHAT_MODEL=qwen2.5:7b`, `OLLAMA_CHAT_MODEL=mistral`, …
Any model Ollama can `pull` works; embeddings need an embedding model
(`nomic-embed-text`, `mxbai-embed-large`, `bge-m3`, …).

### GPU (optional)

Uncomment the `deploy.resources` block in `docker-compose.yml` (NVIDIA), or run the
image with `--gpus all`. CPU-only works out of the box.

---

## HTTP API

| Method & path | Body | Description |
|---|---|---|
| `POST /api/chat` | `{ "message": "..." }` | Ask a question → `{ "answer": "...", "sources": [...] }` |
| `POST /api/ingest` | — | Re-scan the vault and rebuild the RAG index |
| `GET /api/status` | — | Indexing state: `{ state, vaultPath, notesIndexed, chunksIndexed, lastIngestedAt, lastError }` |

`Source` entries contain `title`, `path`, `snippet`, `score`.

---

## How it works

1. **Ingest** — `ObsidianVaultLoader` walks the vault, skipping `.obsidian`, `.trash`,
   `.git`, hidden and tooling directories. Only `*.md` notes are read.
2. **Parse Obsidian** — YAML frontmatter is stripped; `title`, `tags`, `aliases`,
   inline `#tags`, `[[wiki-links]]`, folder and note title are captured as document
   metadata; a title is derived from frontmatter → first `# H1` → file name.
3. **Chunk** — `TokenTextSplitter` splits notes into ~800-token chunks with overlap.
4. **Embed** — chunks are embedded with Ollama (`nomic-embed-text`) in batches and
   stored in a `SimpleVectorStore`.
5. **Retrieve + generate** — for each question, the top-k most similar chunks are
   retrieved; a grounded system prompt instructs the model to answer **only** from
   that context, cite note titles, and say it doesn't know otherwise.
6. **Re-index** — `POST /api/ingest` rebuilds the index atomically (a failed run
   never corrupts the live index); the app also (re)indexes on startup in the
   background.

---

## Local development (no Docker)

Requires Java 25 + a running [Ollama](https://ollama.com).

```bash
# start Ollama and pull models
ollama serve &
ollama pull llama3.2
ollama pull nomic-embed-text

# point at your vault and run
VAULT_PATH=/path/to/ObsidianVault ./gradlew bootRun
```

Open http://localhost:8080.

### Build & test

```bash
./gradlew build          # compile + run tests + build bootJar
./gradlew test
```

---

## Project layout

```
src/main/java/com/olgabiro/momentum/
  MomentumApplication.java
  config/KnowledgeBaseProperties.java      # `knowledge.*` settings
  ingest/ObsidianVaultLoader.java          # Obsidian vault -> Spring AI Documents
  ingest/KnowledgeBaseService.java         # chunk + embed + SimpleVectorStore + reindex
  ingest/IngestionResult.java / IngestionStatus.java
  chat/ChatService.java                    # RAG prompt + ChatClient (Ollama)
  web/ChatController.java                  # POST /api/chat
  web/KnowledgeBaseController.java         # POST /api/ingest, GET /api/status
  web/ChatRequest.java / ChatResponse.java
src/main/resources/
  application.yaml
  static/                                  # modern single-page chat UI (index.html, css, js)
Dockerfile                                 # multi-stage; bundles app + Ollama
docker/entrypoint.sh                       # starts Ollama, pulls models, runs app
docker-compose.yml
```

> **Note:** the original "Momentum — Personal Developer Attention Dashboard" spec
> (`project_spec.md`) has been superseded by this pivot; it remains in the repo for
> reference. This work happens on the `pivot/spring-ai-knowledge-base` branch; `main`
> is untouched, and any uncommitted work you had was saved to a git stash
> (`git stash list`, recover with `git checkout main && git stash pop`).
