package com.olgabiro.momentum.ingest;

/**
 * Snapshot of the current knowledge-base indexing state.
 */
public record IngestionStatus(
        State state,
        String vaultPath,
        int notesIndexed,
        int chunksIndexed,
        String lastIngestedAt,
        String lastError
) {

    public enum State {
        IDLE, INDEXING, READY, ERROR
    }
}
