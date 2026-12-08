package org.booklore.model.dto;

import jakarta.validation.constraints.NotEmpty;
import lombok.Data;

import java.util.List;

@Data
public class TranslationRequest {
    @NotEmpty
    private List<String> texts;
    private String sourceLang = "EN";
    private String targetLang = "RU";
    private boolean align = false;
}
