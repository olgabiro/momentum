package com.olgabiro.momentum.web;

import com.olgabiro.momentum.ingest.IngestionResult;
import com.olgabiro.momentum.ingest.IngestionStatus;
import com.olgabiro.momentum.ingest.KnowledgeBaseService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Knowledge-base management endpoints.
 */
@RestController
@RequestMapping("/api")
public class KnowledgeBaseController {

    private final KnowledgeBaseService knowledgeBase;

    public KnowledgeBaseController(KnowledgeBaseService knowledgeBase) {
        this.knowledgeBase = knowledgeBase;
    }

    /** Rebuilds the RAG index from the Obsidian vault. */
    @PostMapping("/ingest")
    public IngestionResult ingest() {
        return knowledgeBase.reindex();
    }

    /** Current indexing state. */
    @GetMapping("/status")
    public IngestionStatus status() {
        return knowledgeBase.status();
    }
}
