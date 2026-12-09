package org.booklore.service.translation;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.booklore.exception.ApiError;
import org.booklore.model.dto.DeepLResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Slf4j
@Service
@RequiredArgsConstructor
public class DeepLClient {

    static final String FREE_BASE_URL = "https://api-free.deepl.com";
    static final String PRO_BASE_URL = "https://api.deepl.com";

    private final RestClient restClient;

    public static String resolveBaseUrl(String apiKey) {
        return apiKey.endsWith(":fx") ? FREE_BASE_URL : PRO_BASE_URL;
    }

    public DeepLResponse translate(
            String apiKey, List<String> texts, String sourceLang, String targetLang, boolean aligned, String context) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("text", texts);
        if (sourceLang != null && !sourceLang.isBlank()) {
            body.put("source_lang", sourceLang);
        }
        body.put("target_lang", targetLang);
        if (context != null && !context.isBlank()) {
            body.put("context", context);
        }
        if (aligned) {
            body.put("tag_handling", "xml");
            body.put("tag_handling_version", "v2");
        }

        try {
            DeepLResponse response = restClient.post()
                    .uri(resolveBaseUrl(apiKey) + "/v2/translate")
                    .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                    .header(HttpHeaders.AUTHORIZATION, "DeepL-Auth-Key " + apiKey)
                    .body(body)
                    .retrieve()
                    .body(DeepLResponse.class);

            if (response == null || response.getTranslations() == null) {
                throw ApiError.INTERNAL_SERVER_ERROR.createException("DeepL returned an empty translation response.");
            }
            return response;
        } catch (RestClientResponseException e) {
            throw mapFailure(e);
        } catch (RestClientException e) {
            log.warn("DeepL request could not be completed: {}", e.getMessage());
            throw ApiError.INTERNAL_SERVER_ERROR.createException(
                    "DeepL is unreachable. Check the network connection and try again.");
        }
    }

    private RuntimeException mapFailure(RestClientResponseException e) {
        int status = e.getStatusCode().value();
        log.warn("DeepL request failed with status {}", status);

        if (status == 456) {
            return ApiError.GENERIC_BAD_REQUEST.createException("DeepL monthly translation quota is exhausted.");
        }
        if (status == 403 || status == 401) {
            return ApiError.GENERIC_BAD_REQUEST.createException("DeepL rejected the configured API key.");
        }
        if (status == 429) {
            return ApiError.GENERIC_BAD_REQUEST.createException("DeepL rate limit reached. Try again later.");
        }
        if (status >= 400 && status < 500) {
            return ApiError.GENERIC_BAD_REQUEST.createException("DeepL rejected the translation request.");
        }
        return ApiError.INTERNAL_SERVER_ERROR.createException("DeepL translation request failed.");
    }
}
