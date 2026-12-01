package com.olgabiro.momentum.ingest;

import com.olgabiro.momentum.config.KnowledgeBaseProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.transformer.splitter.TokenTextSplitter;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.SimpleVectorStore;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Builds and queries the RAG knowledge base backed by the Obsidian vault.
 *
 * <p>Notes are loaded, chunked with {@link TokenTextSplitter}, embedded via the
 * configured {@link EmbeddingModel} (Ollama) and stored in an in-memory
 * {@link SimpleVectorStore}. The whole index is rebuilt atomically on
 * {@link #reindex()}; a failed run never corrupts the currently serving
 * index.</p>
 */
@Service
public class KnowledgeBaseService {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeBaseService.class);

    /** Max documents sent to the embedding model in one batch. */
    private static final int EMBED_BATCH_SIZE = 64;

    private final EmbeddingModel embeddingModel;
    private final ObsidianVaultLoader vaultLoader;
    private final KnowledgeBaseProperties properties;
    private final TokenTextSplitter splitter;

    /** Currently serving index; swapped atomically after a successful rebuild. */
    private final AtomicReference<SimpleVectorStore> storeRef;

    private volatile IngestionStatus status;

    public KnowledgeBaseService(EmbeddingModel embeddingModel,
                                ObsidianVaultLoader vaultLoader,
                                KnowledgeBaseProperties properties) {
        this.embeddingModel = embeddingModel;
        this.vaultLoader = vaultLoader;
        this.properties = properties;
        this.splitter = TokenTextSplitter.builder()
                .withChunkSize(Math.max(1, properties.getChunkSize()))
                .withChunkOverlap(Math.max(0, properties.getChunkOverlap()))
                .withMinChunkSizeChars(1)
                .withMinChunkLengthToEmbed(1)
                .build();
        this.storeRef = new AtomicReference<>(newStore());
        this.status = new IngestionStatus(
                IngestionStatus.State.IDLE, vaultRoot().toString(), 0, 0, null, null);
    }

    // ------------------------------------------------------------------
    // Lifecycle
    // ------------------------------------------------------------------

    @EventListener(ApplicationReadyEvent.class)
    public void onApplicationReady() {
        if (!properties.isIngestOnStartup()) {
            return;
        }
        // Index in the background so the HTTP server becomes available immediately.
        Thread.ofVirtual().name("knowledge-base-ingest").start(this::reindexSafely);
    }

    private void reindexSafely() {
        try {
            reindex();
        } catch (Exception e) {
            log.error("Knowledge base indexing failed", e);
        }
    }

    // ------------------------------------------------------------------
    // Indexing
    // ------------------------------------------------------------------

    /**
     * Rebuilds the index from the vault. Thread-safe; concurrent callers are serialized.
     */
    public synchronized IngestionResult reindex() {
        Path vault = vaultRoot();
        Instant startedAt = Instant.now();
        setStatus(IngestionStatus.State.INDEXING, vault, status.notesIndexed(), status.chunksIndexed(), status.lastIngestedAt(), null);
        log.info("Indexing Obsidian vault: {}", vault);

        try {
            List<Document> notes = vaultLoader.load(vault);
            List<Document> chunks = splitter.split(notes);

            SimpleVectorStore rebuilt = newStore();
            addInBatches(rebuilt, chunks);

            storeRef.set(rebuilt);

            long millis = Duration.between(startedAt, Instant.now()).toMillis();
            setStatus(IngestionStatus.State.READY, vault, notes.size(), chunks.size(), startedAt.toString(), null);
            log.info("Indexed {} note(s) into {} chunk(s) in {} ms", notes.size(), chunks.size(), millis);
            return new IngestionResult(notes.size(), chunks.size(), millis, vault.toString());
        } catch (Exception e) {
            String message = e.getClass().getSimpleName() + ": " + e.getMessage();
            setStatus(IngestionStatus.State.ERROR, vault, status.notesIndexed(), status.chunksIndexed(), status.lastIngestedAt(), message);
            throw new KnowledgeBaseIngestionException("Failed to index vault: " + vault, e);
        }
    }

    private void addInBatches(SimpleVectorStore store, List<Document> chunks) {
        for (int i = 0; i < chunks.size(); i += EMBED_BATCH_SIZE) {
            List<Document> batch = chunks.subList(i, Math.min(i + EMBED_BATCH_SIZE, chunks.size()));
            store.add(new ArrayList<>(batch));
        }
    }

    // ------------------------------------------------------------------
    // Retrieval
    // ------------------------------------------------------------------

    /**
     * Retrieves the most relevant chunks for a natural-language query.
     */
    public List<Document> retrieve(String query, int topK) {
        if (query == null || query.isBlank()) {
            return List.of();
        }
        SearchRequest request = SearchRequest.builder()
                .query(query)
                .topK(Math.max(1, topK))
                .similarityThreshold(properties.getSimilarityThreshold())
                .build();
        return vectorStore().similaritySearch(request);
    }

    public VectorStore vectorStore() {
        return storeRef.get();
    }

    public IngestionStatus status() {
        return status;
    }

    // ------------------------------------------------------------------
    // Internals
    // ------------------------------------------------------------------

    private SimpleVectorStore newStore() {
        return SimpleVectorStore.builder(embeddingModel).build();
    }

    private Path vaultRoot() {
        return Path.of(properties.getVaultPath()).toAbsolutePath().normalize();
    }

    private void setStatus(IngestionStatus.State state, Path vault, int notes, int chunks, String lastIngestedAt, String lastError) {
        this.status = new IngestionStatus(state, vault.toString(), notes, chunks, lastIngestedAt, lastError);
    }

    public static class KnowledgeBaseIngestionException extends RuntimeException {
        public KnowledgeBaseIngestionException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
