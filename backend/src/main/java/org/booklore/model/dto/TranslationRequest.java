package org.booklore.model.dto;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.List;

@Data
public class TranslationRequest {
    @NotEmpty
    @Size(max = 200)
    private List<@NotNull String> texts;
    private String sourceLang;
    private String targetLang = "RU";
    private boolean align = false;
}
