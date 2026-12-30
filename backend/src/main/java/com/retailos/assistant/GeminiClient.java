package com.retailos.assistant;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Semaphore;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import static com.retailos.assistant.AssistantModels.ProviderStatus;

@Component
class GeminiClient {
    static final String GOOGLE_ENDPOINT = "https://generativelanguage.googleapis.com";
    private static final String INSTRUCTION = """
        You summarize RetailOS store metrics. Use only the supplied JSON. Give two or three short sentences in plain text.
        Mention missing profit data when relevant. Distinguish revenue excluding GST from net money collected.
        Availability is a current snapshot. Avoid assuming causes, trends or reorder quantities that the data does not support.
        """;
    private final RestClient http;
    private final String apiKey;
    private final String model;
    private final Semaphore concurrent = new Semaphore(4);

    @Autowired
    GeminiClient(@Value("${retailos.gemini.api-key}") String apiKey, @Value("${retailos.gemini.model}") String model) {
        this(apiKey, model, client());
    }

    GeminiClient(String apiKey, String model, RestClient http) {
        if (!model.matches("gemini-[a-z0-9][a-z0-9.-]{0,80}")) {
            throw new IllegalArgumentException("GEMINI_MODEL must be a Gemini model ID");
        }
        this.apiKey = apiKey;
        this.model = model;
        this.http = http;
    }

    Result explain(String factsJson) {
        if (apiKey.isBlank()) {
            return new Result(ProviderStatus.NOT_CONFIGURED, null);
        }
        if (!concurrent.tryAcquire()) {
            return new Result(ProviderStatus.BUSY, null);
        }
        try {
            JsonNode body = http.post().uri("/v1beta/models/{model}:generateContent", model)
                .header("x-goog-api-key", apiKey)
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("systemInstruction", content(INSTRUCTION), "contents", List.of(content(factsJson)),
                    "generationConfig", Map.of("candidateCount", 1, "maxOutputTokens", 800)))
                .retrieve().body(JsonNode.class);
            if (body == null) {
                return new Result(ProviderStatus.UNAVAILABLE, null);
            }
            JsonNode candidate = body.path("candidates").path(0);
            if (!"STOP".equals(candidate.path("finishReason").asText())) {
                return new Result(ProviderStatus.UNAVAILABLE, null);
            }
            var result = new StringBuilder();
            for (JsonNode part : candidate.path("content").path("parts")) {
                if (!part.path("thought").asBoolean() && part.path("text").isTextual()) {
                    result.append(part.path("text").asText());
                }
            }
            String narrative = result.toString().strip();
            return narrative.isEmpty() || narrative.length() > 3000
                ? new Result(ProviderStatus.UNAVAILABLE, null) : new Result(ProviderStatus.AVAILABLE, narrative);
        } catch (RestClientException exception) {
            return new Result(ProviderStatus.UNAVAILABLE, null);
        } finally {
            concurrent.release();
        }
    }

    private static Map<String, Object> content(String text) {
        return Map.of("parts", List.of(Map.of("text", text)));
    }

    private static RestClient client() {
        HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3))
            .followRedirects(HttpClient.Redirect.NEVER).build();
        var factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(Duration.ofSeconds(12));
        return RestClient.builder().baseUrl(GOOGLE_ENDPOINT).requestFactory(factory).build();
    }

    record Result(ProviderStatus status, String narrative) {}
}
