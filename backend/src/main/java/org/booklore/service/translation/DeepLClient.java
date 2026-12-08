package org.booklore.service.translation;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.booklore.exception.ApiError;
import org.booklore.model.dto.TranslationResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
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

    public TranslationResponse translate(String apiKey, List<String> texts, String targetLang) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("text", texts);
        body.put("target_lang", targetLang);

        try {
            TranslationResponse.DeepLResponse response = restClient.post()
                    .uri(resolveBaseUrl(apiKey) + "/v2/translate")
                    .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                    .header(HttpHeaders.AUTHORIZATION, "DeepL-Auth-Key " + apiKey)
                    .body(body)
                    .retrieve()
                    .body(TranslationResponse.DeepLResponse.class);

            TranslationResponse mapped = new TranslationResponse();
            if (response != null && response.getTranslations() != null) {
                mapped.setTranslations(response.getTranslations().stream()
                        .map(TranslationResponse.DeepLTranslation::getText)
                        .toList());
                mapped.setDetectedSourceLang(response.getTranslations().stream()
                        .findFirst()
                        .map(TranslationResponse.DeepLTranslation::getDetectedSourceLanguage)
                        .orElse(null));
            }
            return mapped;
        } catch (RestClientResponseException e) {
            throw mapFailure(e);
        }
    }

    private RuntimeException mapFailure(RestClientResponseException e) {
        int status = e.getStatusCode().value();
        log.warn("DeepL request failed with status {}: {}", status, e.getResponseBodyAsString());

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
