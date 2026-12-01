package com.olgabiro.momentum.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Configuration for the Obsidian knowledge base.
 *
 * <p>All values can be overridden via environment variables or
 * {@code application.yaml}. Sensible defaults are provided.</p>
 */
@ConfigurationProperties(prefix = "knowledge")
public class KnowledgeBaseProperties {

    /** Filesystem path to the Obsidian vault root. */
    private String vaultPath = "./vault";

    /** Approximate token size of each text chunk. */
    private int chunkSize = 800;

    /** Token overlap between consecutive chunks. */
    private int chunkOverlap = 100;

    /** Number of chunks retrieved per query. */
    private int topK = 4;

    /** Minimum cosine-similarity score for a retrieved chunk (0.0 = no filtering). */
    private double similarityThreshold = 0.0;

    /** Whether to (re)index the vault when the application starts. */
    private boolean ingestOnStartup = true;

    public String getVaultPath() {
        return vaultPath;
    }

    public void setVaultPath(String vaultPath) {
        this.vaultPath = vaultPath;
    }

    public int getChunkSize() {
        return chunkSize;
    }

    public void setChunkSize(int chunkSize) {
        this.chunkSize = chunkSize;
    }

    public int getChunkOverlap() {
        return chunkOverlap;
    }

    public void setChunkOverlap(int chunkOverlap) {
        this.chunkOverlap = chunkOverlap;
    }

    public int getTopK() {
        return topK;
    }

    public void setTopK(int topK) {
        this.topK = topK;
    }

    public double getSimilarityThreshold() {
        return similarityThreshold;
    }

    public void setSimilarityThreshold(double similarityThreshold) {
        this.similarityThreshold = similarityThreshold;
    }

    public boolean isIngestOnStartup() {
        return ingestOnStartup;
    }

    public void setIngestOnStartup(boolean ingestOnStartup) {
        this.ingestOnStartup = ingestOnStartup;
    }
}
