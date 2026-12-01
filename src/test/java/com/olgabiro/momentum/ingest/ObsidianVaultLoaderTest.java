package com.olgabiro.momentum.ingest;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.ai.document.Document;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ObsidianVaultLoaderTest {

    private final ObsidianVaultLoader loader = new ObsidianVaultLoader();

    @Test
    void loadsMarkdownNotesAndSkipsObsidianInternals(@TempDir Path vault) throws IOException {
        Files.createDirectories(vault.resolve("notes"));
        Files.createDirectories(vault.resolve(".obsidian"));
        Files.createDirectories(vault.resolve(".trash"));

        Files.writeString(vault.resolve("notes/Ideas.md"), """
                ---
                title: My Ideas
                tags: [project, writing]
                ---
                # Heading ignored

                Some content with a #inline-tag and a [[Wiki Link]].
                """, StandardCharsets.UTF_8);

        // Not notes:
        Files.writeString(vault.resolve("notes/plain.txt"), "not markdown", StandardCharsets.UTF_8);
        Files.writeString(vault.resolve(".obsidian/config.md"), "internal", StandardCharsets.UTF_8);
        Files.writeString(vault.resolve(".trash/old.md"), "trashed", StandardCharsets.UTF_8);

        // Blank note should be skipped:
        Files.writeString(vault.resolve("empty.md"), "   \n", StandardCharsets.UTF_8);

        List<Document> docs = loader.load(vault);

        assertThat(docs).hasSize(1);
        Document doc = docs.getFirst();
        assertThat(doc.getText()).contains("Some content with a #inline-tag and a [[Wiki Link]].");
        assertThat(doc.getText()).doesNotContain("---"); // frontmatter stripped
        assertThat(doc.getMetadata())
                .containsEntry("title", "My Ideas")
                .containsEntry("source", "notes/Ideas.md")
                .containsEntry("folder", "notes")
                .containsEntry("format", "obsidian-markdown");
        assertThat((List<String>) doc.getMetadata().get("tags")).contains("project", "writing", "inline-tag");
        assertThat((List<String>) doc.getMetadata().get("wikiLinks")).containsExactly("Wiki Link");
    }

    @Test
    void derivesTitleFromFirstHeadingThenFileName(@TempDir Path vault) throws IOException {
        Files.writeString(vault.resolve("no-title.md"), "# Heading Title\n\nbody", StandardCharsets.UTF_8);
        Files.writeString(vault.resolve("plain-name.md"), "just body", StandardCharsets.UTF_8);

        List<Document> docs = loader.load(vault);

        assertThat(docs).hasSize(2);
        assertThat(docs.get(0).getMetadata().get("title")).isEqualTo("Heading Title");
        assertThat(docs.get(1).getMetadata().get("title")).isEqualTo("plain-name");
    }
}
