package org.booklore.service.translation;

import org.booklore.exception.APIException;
import org.booklore.model.dto.DeepLResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class DeepLClientTest {

    private MockRestServiceServer server;
    private DeepLClient client;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        client = new DeepLClient(builder.build());
    }

    @Test
    @DisplayName("Should use the free endpoint for keys ending in :fx and the pro endpoint otherwise")
    void resolveBaseUrl_shouldPickEndpointByKeySuffix() {
        assertEquals("https://api-free.deepl.com", DeepLClient.resolveBaseUrl("abc:fx"));
        assertEquals("https://api.deepl.com", DeepLClient.resolveBaseUrl("abc-123"));
    }

    @Test
    @DisplayName("Should post texts to DeepL and map the response")
    void translate_shouldSendRequestAndMapResponse() {
        server.expect(requestTo("https://api-free.deepl.com/v2/translate"))
                .andExpect(method(org.springframework.http.HttpMethod.POST))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "DeepL-Auth-Key abc:fx"))
                .andExpect(content().json("""
                        {"text": ["Hello"], "source_lang": "EN", "target_lang": "RU"}
                        """))
                .andRespond(withSuccess("""
                        {"translations": [{"detected_source_language": "EN", "text": "Привет"}]}
                        """, MediaType.APPLICATION_JSON));

        DeepLResponse response = client.translate("abc:fx", List.of("Hello"), "EN", "RU", false, null);

        assertEquals(1, response.getTranslations().size());
        assertEquals("Привет", response.getTranslations().getFirst().getText());
        assertEquals("EN", response.getTranslations().getFirst().getDetectedSourceLanguage());
        server.verify();
    }

    @Test
    @DisplayName("Should request XML tag handling when alignment is requested")
    void translate_whenAligned_shouldEnableXmlTagHandling() {
        server.expect(requestTo("https://api.deepl.com/v2/translate"))
                .andExpect(content().json("""
                        {"text": ["<x id=\\"0\\">Hello</x>"], "source_lang": "EN", "target_lang": "RU",
                         "tag_handling": "xml", "tag_handling_version": "v2"}
                        """))
                .andRespond(withSuccess("""
                        {"translations": [{"detected_source_language": "EN", "text": "<x id=\\"0\\">Привет</x>"}]}
                        """, MediaType.APPLICATION_JSON));

        client.translate("pro-key", List.of("<x id=\"0\">Hello</x>"), "EN", "RU", true, null);

        server.verify();
    }

    @Test
    @DisplayName("Should forward surrounding text as DeepL context")
    void translate_withContext_shouldSendContext() {
        server.expect(requestTo("https://api-free.deepl.com/v2/translate"))
                .andExpect(content().json("""
                        {"text": ["She left."], "target_lang": "RU", "context": "Anna opened the door."}
                        """))
                .andRespond(withSuccess("""
                        {"translations": [{"detected_source_language": "EN", "text": "Она ушла."}]}
                        """, MediaType.APPLICATION_JSON));

        client.translate("abc:fx", List.of("She left."), null, "RU", false, "Anna opened the door.");

        server.verify();
    }

    @Test
    @DisplayName("Should map network failures to DeepL into a clear API failure")
    void translate_whenDeepLUnreachable_shouldThrowMappedException() {
        server.expect(requestTo("https://api-free.deepl.com/v2/translate"))
                .andRespond(withException(new java.io.IOException("connection reset")));

        APIException thrown = assertThrows(APIException.class,
                () -> client.translate("abc:fx", List.of("Hello"), "EN", "RU", false, null));

        assertEquals(500, thrown.getStatus().value());
        assertTrue(thrown.getMessage().contains("unreachable"));
    }

    @Test
    @DisplayName("Should map DeepL quota errors to a clear API failure")
    void translate_whenQuotaExhausted_shouldThrowMappedException() {        server.expect(requestTo("https://api-free.deepl.com/v2/translate"))
                .andRespond(withStatus(org.springframework.http.HttpStatusCode.valueOf(456))
                        .body("Quota exceeded"));

        APIException thrown = assertThrows(APIException.class,
                () -> client.translate("abc:fx", List.of("Hello"), "EN", "RU", false, null));

        assertEquals(400, thrown.getStatus().value());
        assertTrue(thrown.getMessage().contains("quota"));
    }
}
