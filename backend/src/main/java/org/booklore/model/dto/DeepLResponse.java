package org.booklore.model.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;

import java.util.ArrayList;
import java.util.List;

@Data
public class DeepLResponse {
    private List<Translation> translations = new ArrayList<>();

    @Data
    public static class Translation {
        private String text;

        @JsonProperty("detected_source_language")
        private String detectedSourceLanguage;
    }
}
