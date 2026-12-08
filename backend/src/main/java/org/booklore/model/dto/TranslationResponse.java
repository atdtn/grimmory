package org.booklore.model.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;

import java.util.ArrayList;
import java.util.List;

@Data
public class TranslationResponse {
    private List<String> translations = new ArrayList<>();
    private String detectedSourceLang;

    @Data
    public static class DeepLResponse {
        private List<DeepLTranslation> translations = new ArrayList<>();
    }

    @Data
    public static class DeepLTranslation {
        private String text;

        @JsonProperty("detected_source_language")
        private String detectedSourceLanguage;
    }
}
