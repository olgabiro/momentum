# syntax=docker/dockerfile:1
###############################################################################
# Momentum Knowledge Base
# Spring Boot + Spring AI + Ollama, packaged as a single self-contained image.
###############################################################################

# ---------- Stage 1: build the Spring Boot jar ----------
FROM eclipse-temurin:25-jdk AS build
WORKDIR /build

# Gradle wrapper + build scripts first for layer caching
COPY gradlew ./
COPY gradle ./gradle
COPY build.gradle.kts settings.gradle.kts ./
RUN chmod +x gradlew && ./gradlew --no-daemon --quiet dependencies >/dev/null 2>&1 || true

COPY src ./src
RUN ./gradlew --no-daemon --quiet -x test clean bootJar

# ---------- Stage 2: Ollama binaries ----------
FROM ollama/ollama:latest AS ollama

# ---------- Stage 3: runtime ----------
FROM eclipse-temurin:25-jre

# Tools + Ollama runtime libs
RUN apt-get update \
 && apt-get install -y --no-install-recommends curl ca-certificates libgomp1 \
 && rm -rf /var/lib/apt/lists/*

# Bring Ollama into this image
COPY --from=ollama /usr/bin/ollama /usr/bin/ollama
COPY --from=ollama /usr/lib/ollama /usr/lib/ollama
ENV OLLAMA_HOST=127.0.0.1:11434

WORKDIR /app
COPY --from=build /build/build/libs/*.jar /app/app.jar
COPY docker/entrypoint.sh /entrypoint.sh
RUN chmod +x /entrypoint.sh

# --- configuration (override at runtime) ---
ENV OLLAMA_BASE_URL=http://localhost:11434 \
    OLLAMA_CHAT_MODEL=llama3.2 \
    OLLAMA_EMBED_MODEL=nomic-embed-text \
    VAULT_PATH=/vault \
    SERVER_PORT=8080 \
    # where downloaded Ollama models are cached
    OLLAMA_MODELS=/root/.ollama/models

# Obsidian vault mount + Ollama model cache + app state
VOLUME ["/vault", "/root/.ollama"]

EXPOSE 8080
# Ollama is also reachable inside the container on 11434

ENTRYPOINT ["/entrypoint.sh"]
