package com.olgabiro.momentum.ingest;

/**
 * Outcome of a (re)indexing run.
 */
public record IngestionResult(
        int notesIndexed,
        int chunksIndexed,
        long durationMillis,
        String vaultPath
) {
}
