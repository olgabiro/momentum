package com.olgabiro.momentum.chat;

import com.olgabiro.momentum.ingest.KnowledgeBaseService;

import com.olgabiro.momentum.config.KnowledgeBaseProperties;
import com.olgabiro.momentum.web.ChatRequest;
import com.olgabiro.momentum.web.ChatResponse;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.document.Document;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * Retrieval-Augmented Generation over the Obsidian knowledge base.
 *
 * <p>Retrieves relevant chunks from the vector store, stuffs them into the
 * prompt, and asks the chat model (Ollama) to answer grounded in that context,
 * citing the note titles it used.</p>
 */
@Service
public class ChatService {

    private static final String SYSTEM_PROMPT = """
            You are a helpful assistant that answers questions using ONLY the
            user's personal knowledge base (notes from their Obsidian vault).

            Rules:
            - Answer strictly from the CONTEXT provided in the user message.
            - If the answer is not contained in the context, say you don't know
              and that it isn't in the knowledge base. Do not invent facts.
            - Cite the note titles you used, e.g. (see "Note Title").
            - Be concise and clear. Use Markdown where helpful.
            """;

    private static final int SNIPPET_LENGTH = 280;

    private final ChatClient chatClient;
    private final KnowledgeBaseService knowledgeBase;
    private final KnowledgeBaseProperties properties;

    public ChatService(ChatModel chatModel,
                       KnowledgeBaseService knowledgeBase,
                       KnowledgeBaseProperties properties) {
        this.chatClient = ChatClient.builder(chatModel).build();
        this.knowledgeBase = knowledgeBase;
        this.properties = properties;
    }

    public ChatResponse chat(ChatRequest request) {
        String question = request.message().strip();

        List<Document> relevant = knowledgeBase.retrieve(question, properties.getTopK());

        String userPrompt = """
                CONTEXT (excerpts from the knowledge base):
                %s

                QUESTION:
                %s

                Answer the question using only the context above.
                """.formatted(buildContext(relevant), question);

        String answer = chatClient.prompt()
                .system(SYSTEM_PROMPT)
                .user(userPrompt)
                .call()
                .content();

        return new ChatResponse(answer, toSources(relevant));
    }

    private String buildContext(List<Document> relevant) {
        if (relevant.isEmpty()) {
            return "(no relevant notes found)";
        }
        StringBuilder context = new StringBuilder();
        for (int i = 0; i < relevant.size(); i++) {
            Document doc = relevant.get(i);
            String title = stringMetadata(doc, "title", "untitled");
            String source = stringMetadata(doc, "source", "");
            context.append("--- excerpt ").append(i + 1).append(" ---\n");
            context.append("note: ").append(title);
            if (!source.isBlank()) {
                context.append(" (").append(source).append(")");
            }
            context.append('\n');
            context.append(doc.getText() == null ? "" : doc.getText().strip());
            context.append("\n\n");
        }
        return context.toString().strip();
    }

    private List<ChatResponse.Source> toSources(List<Document> relevant) {
        return relevant.stream()
                .map(doc -> new ChatResponse.Source(
                        stringMetadata(doc, "title", "untitled"),
                        stringMetadata(doc, "source", stringMetadata(doc, "path", "")),
                        snippet(doc.getText()),
                        doc.getScore()))
                .toList();
    }

    private String snippet(String text) {
        if (text == null) {
            return "";
        }
        String cleaned = text.replaceAll("\\s+", " ").strip();
        return cleaned.length() <= SNIPPET_LENGTH ? cleaned : cleaned.substring(0, SNIPPET_LENGTH) + "…";
    }

    private String stringMetadata(Document doc, String key, String fallback) {
        Object value = doc.getMetadata().get(key);
        return value == null ? fallback : value.toString();
    }
}
