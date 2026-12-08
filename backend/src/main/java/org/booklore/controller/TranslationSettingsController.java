package org.booklore.controller;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.booklore.model.dto.TranslationSettings;
import org.booklore.model.dto.UpdateTranslationSettingsRequest;
import org.booklore.service.translation.TranslationSettingsService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/translation-settings")
@RequiredArgsConstructor
@Tag(name = "Translation Settings", description = "Endpoints for managing reader translation settings")
public class TranslationSettingsController {

    private final TranslationSettingsService translationSettingsService;

    @Operation(summary = "Get translation settings", description = "Retrieve the current user's translation settings.")
    @ApiResponse(responseCode = "200", description = "Settings returned successfully")
    @GetMapping
    public ResponseEntity<TranslationSettings> getSettings() {
        return ResponseEntity.ok(translationSettingsService.getCurrentUserSettings());
    }

    @Operation(summary = "Update translation settings", description = "Update the current user's translation settings.")
    @ApiResponse(responseCode = "200", description = "Settings updated successfully")
    @PutMapping
    public ResponseEntity<TranslationSettings> updateSettings(@RequestBody @Valid UpdateTranslationSettingsRequest settings) {
        return ResponseEntity.ok(translationSettingsService.updateCurrentUserSettings(settings));
    }
}
