package com.retailos.assistant;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import static com.retailos.assistant.AssistantModels.ProviderStatus;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

class GeminiClientTest {
    @Test
    void sendsOnlyReportPayloadAndReadsVisibleText() {
        var builder = RestClient.builder().baseUrl(GeminiClient.GOOGLE_ENDPOINT);
        var server = MockRestServiceServer.bindTo(builder).build();
        String facts = "{\"topic\":\"SALES_SUMMARY\",\"orders\":2}";
        server.expect(requestTo(GeminiClient.GOOGLE_ENDPOINT + "/v1beta/models/gemini-test:generateContent"))
            .andExpect(method(HttpMethod.POST)).andExpect(header("x-goog-api-key", "test-key"))
            .andExpect(jsonPath("$.contents[0].parts[0].text").value(facts))
            .andExpect(jsonPath("$.tools").doesNotExist())
            .andRespond(withSuccess("""
                {"candidates":[{"finishReason":"STOP","content":{"parts":[
                    {"thought":true,"text":"internal"}, {"text":"Two orders qualified."}]}}]}
                """, MediaType.APPLICATION_JSON));
        var result = new GeminiClient("test-key", "gemini-test", builder.build()).explain(facts);
        assertEquals(ProviderStatus.AVAILABLE, result.status());
        assertEquals("Two orders qualified.", result.narrative());
        server.verify();
    }

    @Test
    void handlesProviderErrorsAndBlockedResponses() {
        var builder = RestClient.builder().baseUrl(GeminiClient.GOOGLE_ENDPOINT);
        var server = MockRestServiceServer.bindTo(builder).build();
        String endpoint = GeminiClient.GOOGLE_ENDPOINT + "/v1beta/models/gemini-test:generateContent";
        server.expect(requestTo(endpoint)).andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS));
        server.expect(requestTo(endpoint)).andRespond(withSuccess("""
            {"candidates":[{"finishReason":"SAFETY","content":{"parts":[{"text":"blocked"}]}}]}
            """, MediaType.APPLICATION_JSON));
        var client = new GeminiClient("test-key", "gemini-test", builder.build());
        assertEquals(ProviderStatus.UNAVAILABLE, client.explain("{}").status());
        assertEquals(ProviderStatus.UNAVAILABLE, client.explain("{}").status());
        server.verify();
    }
}
