package com.zija.ai;

import java.util.List;

/**
 * Public boundary for optional AI capabilities.
 *
 * <p>The API deliberately contains no Spring AI types. Provider-specific model clients,
 * tool callbacks and vector-store details stay inside the AI module so another provider
 * can replace the current local-first implementation without changing business modules.
 */
public interface AiApi {

    /** Configured provider identifier, such as {@code ollama}. */
    String providerId();

    /** Complete a prompt through the configured provider. */
    ChatReply complete(ChatRequest request);

    /** Create embeddings for a batch of texts through the configured provider. */
    EmbeddingReply embed(EmbeddingRequest request);

    /** Return the current provider availability without making AI availability a core dependency. */
    AiStatus status();

    /** Current provider and resource status visible to the AI orchestration layer. */
    record AiStatus(
            boolean available,
            String reasonCode,
            String detail,
            String providerId,
            String chatModel,
            String embeddingModel,
            boolean outboundEnabled,
            int requestsPerMinute,
            int maxContextTokens,
            int maxConcurrentRequests,
            int requestTimeoutSeconds,
            int memberRequestsPerMinute
    ) {
    }

    /** A non-null localJsonModel requests JSON from local Ollama only. Blank uses the configured chat model. */
    record ChatRequest(String prompt, String localJsonModel) {
        public ChatRequest(String prompt) {
            this(prompt, null);
        }

        public ChatRequest {
            if (prompt == null || prompt.isBlank()) {
                throw new IllegalArgumentException("prompt must not be blank");
            }
        }
    }

    record ChatReply(String content) {
    }

    record EmbeddingRequest(List<String> inputs) {
        public EmbeddingRequest {
            if (inputs == null || inputs.isEmpty()
                    || inputs.stream().anyMatch(input -> input == null || input.isBlank())) {
                throw new IllegalArgumentException("inputs must contain non-blank values");
            }
            inputs = List.copyOf(inputs);
        }
    }

    record EmbeddingReply(List<float[]> vectors) {
        public EmbeddingReply {
            vectors = List.copyOf(vectors);
        }
    }
}
