package com.olgabiro.momentum.ingest;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.document.Document;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Loads an Obsidian vault (a directory of Markdown files) into Spring AI
 * {@link Document}s.
 *
 * <p>Obsidian conventions are honoured:</p>
 * <ul>
 *   <li>{@code .obsidian}, {@code .trash}, {@code .git} and other hidden or
 *       tooling directories are skipped.</li>
 *   <li>Only {@code *.md} notes are read.</li>
 *   <li>YAML frontmatter is parsed for {@code title}, {@code tags} and
 *       {@code aliases} and removed from the body.</li>
 *   <li>Inline {@code #tags} and {@code [[wiki-links]]} are captured as
 *       metadata.</li>
 *   <li>A note title comes from frontmatter {@code title}, else the first
 *       {@code # H1}, else the file name.</li>
 * </ul>
 */
@Component
public class ObsidianVaultLoader {

    private static final Logger log = LoggerFactory.getLogger(ObsidianVaultLoader.class);

    /** Directories that never contain user notes. */
    private static final List<String> SKIPPED_DIRECTORIES = List.of(
            ".git", ".obsidian", ".trash", ".smart-env", ".makemd", ".space",
            "node_modules", ".vscode", ".idea");

    private static final Pattern FRONTMATTER_DELIMITER = Pattern.compile("^---\\s*$");
    private static final Pattern FRONTMATTER_TITLE = Pattern.compile("(?im)^title\\s*:\\s*(.+?)\\s*$");
    private static final Pattern FRONTMATTER_TAGS = Pattern.compile("(?im)^tags\\s*:\\s*(.+?)\\s*$");
    private static final Pattern FRONTMATTER_ALIASES = Pattern.compile("(?im)^aliases\\s*:\\s*(.+?)\\s*$");
    private static final Pattern H1_HEADING = Pattern.compile("(?m)^#\\s+(.+?)\\s*$");
    private static final Pattern INLINE_TAG = Pattern.compile("(?<![\\w`])#([A-Za-z0-9_][A-Za-z0-9_/-]*)");
    private static final Pattern WIKI_LINK = Pattern.compile("\\[\\[([^\\]|#]+)(?:[|#][^\\]]*)?]]");

    /**
     * Loads every Markdown note under {@code vaultRoot}.
     *
     * @param vaultRoot path to the vault directory
     * @return one {@link Document} per non-empty note, ordered by relative path
     */
    public List<Document> load(Path vaultRoot) {
        if (vaultRoot == null || !Files.isDirectory(vaultRoot)) {
            throw new IllegalArgumentException("Obsidian vault not found: " + vaultRoot);
        }

        List<Path> notes;
        try (Stream<Path> walk = Files.walk(vaultRoot)) {
            notes = walk
                    .filter(Files::isRegularFile)
                    .filter(ObsidianVaultLoader::isMarkdown)
                    .filter(path -> !isInSkippedDirectory(vaultRoot, path))
                    .sorted(Comparator.comparing(Path::toString))
                    .toList();
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to scan vault: " + vaultRoot, e);
        }

        List<Document> documents = new ArrayList<>();
        for (Path note : notes) {
            try {
                Document document = toDocument(vaultRoot, note);
                if (document != null) {
                    documents.add(document);
                }
            } catch (IOException e) {
                log.warn("Skipping unreadable note {}: {}", note, e.getMessage());
            }
        }
        return documents;
    }

    private Document toDocument(Path vaultRoot, Path note) throws IOException {
        String raw = Files.readString(note, StandardCharsets.UTF_8);

        Frontmatter frontmatter = stripFrontmatter(raw);
        String body = frontmatter.body();

        String fileName = stripMarkdownExtension(note.getFileName().toString());
        String relativePath = vaultRoot.relativize(note).toString().replace('\\', '/');

        String title = frontmatter.title();
        if (title == null || title.isBlank()) {
            title = firstHeading(body);
        }
        if (title == null || title.isBlank()) {
            title = fileName;
        }

        // Blank notes carry no knowledge.
        if (body.isBlank()) {
            return null;
        }

        List<String> tags = new ArrayList<>(frontmatter.tags());
        tags.addAll(extractInlineTags(body));
        List<String> wikiLinks = extractWikiLinks(body);

        Path parent = vaultRoot.relativize(note).getParent();
        String folder = parent == null ? "" : parent.toString().replace('\\', '/');

        Instant modified;
        try {
            modified = Files.getLastModifiedTime(note).toInstant();
        } catch (IOException e) {
            modified = Instant.EPOCH;
        }

        Map<String, Object> metadata = new HashMap<>();
        metadata.put("source", relativePath);
        metadata.put("path", note.toAbsolutePath().toString());
        metadata.put("title", title);
        metadata.put("fileName", fileName);
        metadata.put("folder", folder);
        metadata.put("tags", tags);
        metadata.put("aliases", frontmatter.aliases());
        metadata.put("wikiLinks", wikiLinks);
        metadata.put("modified", modified.toString());
        metadata.put("format", "obsidian-markdown");

        return new Document(body.strip(), metadata);
    }

    // ------------------------------------------------------------------
    // Parsing helpers
    // ------------------------------------------------------------------

    private Frontmatter stripFrontmatter(String raw) {
        List<String> lines = raw.lines().toList();
        if (lines.isEmpty() || !FRONTMATTER_DELIMITER.matcher(lines.getFirst()).matches()) {
            return new Frontmatter(null, List.of(), List.of(), raw);
        }

        int end = -1;
        for (int i = 1; i < lines.size(); i++) {
            if (FRONTMATTER_DELIMITER.matcher(lines.get(i)).matches()) {
                end = i;
                break;
            }
        }
        if (end == -1) {
            return new Frontmatter(null, List.of(), List.of(), raw);
        }

        String yaml = String.join("\n", lines.subList(1, end));
        String body = String.join("\n", lines.subList(end + 1, lines.size()));

        String title = firstGroup(FRONTMATTER_TITLE, yaml);
        List<String> tags = parseYamlList(yaml, FRONTMATTER_TAGS);
        List<String> aliases = parseYamlList(yaml, FRONTMATTER_ALIASES);
        return new Frontmatter(unquote(title), tags, aliases, body);
    }

    /** Parses a YAML value that is either inline ({@code [a, b]} / {@code a}) or a block list. */
    private List<String> parseYamlList(String yaml, Pattern keyPattern) {
        Matcher matcher = keyPattern.matcher(yaml);
        if (!matcher.find()) {
            return List.of();
        }
        String value = matcher.group(1).trim();
        List<String> result = new ArrayList<>();
        if (value.startsWith("[") && value.endsWith("]")) {
            String inner = value.substring(1, value.length() - 1).trim();
            if (!inner.isEmpty()) {
                for (String part : inner.split(",")) {
                    String item = unquote(part.trim());
                    if (!item.isEmpty()) {
                        result.add(stripTagHash(item));
                    }
                }
            }
        } else if (!value.isEmpty()) {
            // inline scalar, e.g. "tags: foo" or "tags: foo bar"
            result.add(stripTagHash(unquote(value)));
        } else {
            // block list on following lines:
            //   tags:
            //     - foo
            //     - bar
            int start = matcher.end();
            String rest = yaml.substring(start);
            for (String line : rest.lines().toList()) {
                String trimmed = line.trim();
                if (trimmed.startsWith("-")) {
                    String item = unquote(trimmed.substring(1).trim());
                    if (!item.isEmpty()) {
                        result.add(stripTagHash(item));
                    }
                } else if (!trimmed.isEmpty() && !line.startsWith(" ") && !line.startsWith("\t")) {
                    break; // next key
                }
            }
        }
        return result;
    }

    private List<String> extractInlineTags(String body) {
        List<String> tags = new ArrayList<>();
        Matcher matcher = INLINE_TAG.matcher(stripCode(body));
        while (matcher.find()) {
            String tag = matcher.group(1);
            if (!tags.contains(tag)) {
                tags.add(tag);
            }
        }
        return tags;
    }

    private List<String> extractWikiLinks(String body) {
        List<String> links = new ArrayList<>();
        Matcher matcher = WIKI_LINK.matcher(stripCode(body));
        while (matcher.find()) {
            String target = matcher.group(1).trim();
            if (!target.isEmpty() && !links.contains(target)) {
                links.add(target);
            }
        }
        return links;
    }

    /** Removes fenced code blocks and inline code so tags/links inside them are ignored. */
    private String stripCode(String body) {
        String noFences = body.replaceAll("(?s)```.*?```", " ");
        return noFences.replaceAll("`[^`\\n]*`", " ");
    }

    private String firstHeading(String body) {
        return firstGroup(H1_HEADING, stripCode(body));
    }

    private String firstGroup(Pattern pattern, String input) {
        Matcher matcher = pattern.matcher(input);
        return matcher.find() ? matcher.group(1).trim() : null;
    }

    private static boolean isMarkdown(Path path) {
        String name = path.getFileName().toString().toLowerCase(Locale.ROOT);
        return name.endsWith(".md");
    }

    private static boolean isInSkippedDirectory(Path root, Path path) {
        Path relative = root.relativize(path);
        for (Path part : relative) {
            String name = part.toString();
            if (SKIPPED_DIRECTORIES.contains(name)) {
                return true;
            }
            // hidden directories such as .obsidian / .git / .trash
            if (name.startsWith(".") && !name.equals(relative.getFileName().toString())) {
                return true;
            }
        }
        // hidden file itself
        String fileName = relative.getFileName().toString();
        return fileName.startsWith(".");
    }

    private static String stripMarkdownExtension(String name) {
        return name.toLowerCase(Locale.ROOT).endsWith(".md")
                ? name.substring(0, name.length() - 3)
                : name;
    }

    private static String stripTagHash(String value) {
        return value.startsWith("#") ? value.substring(1) : value;
    }

    private static String unquote(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        if (trimmed.length() >= 2
                && ((trimmed.startsWith("\"") && trimmed.endsWith("\""))
                    || (trimmed.startsWith("'") && trimmed.endsWith("'")))) {
            return trimmed.substring(1, trimmed.length() - 1);
        }
        return trimmed;
    }

    private record Frontmatter(String title, List<String> tags, List<String> aliases, String body) {
    }
}
