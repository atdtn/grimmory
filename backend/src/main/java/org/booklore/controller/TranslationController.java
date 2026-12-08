package org.booklore.controller;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.booklore.config.security.annotation.CheckBookAccess;
import org.booklore.model.dto.TranslationRequest;
import org.booklore.model.dto.TranslationResponse;
import org.booklore.service.translation.TranslationService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/books")
@RequiredArgsConstructor
@Tag(name = "Translation", description = "Endpoints for translating reader text via DeepL")
public class TranslationController {

    private final TranslationService translationService;

    @Operation(summary = "Translate texts for a book file",
            description = "Translate a list of texts with the current user's DeepL API key. Results are cached per book file.")
    @ApiResponse(responseCode = "200", description = "Texts translated successfully")
    @ApiResponse(responseCode = "400", description = "Missing API key or invalid request")
    @CheckBookAccess(bookIdParam = "bookId")
    @PostMapping("/{bookId}/files/{bookFileId}/translations")
    public ResponseEntity<TranslationResponse> translate(
            @PathVariable Long bookId,
            @PathVariable Long bookFileId,
            @RequestBody @Valid TranslationRequest request) {
        return ResponseEntity.ok(translationService.translate(bookId, bookFileId, request));
    }
}
