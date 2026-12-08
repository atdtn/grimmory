package org.booklore.controller;

import org.booklore.model.dto.TranslationSettings;
import org.booklore.model.dto.UpdateTranslationSettingsRequest;
import org.booklore.service.translation.TranslationSettingsService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TranslationSettingsControllerTest {

    @Mock
    private TranslationSettingsService translationSettingsService;

    @InjectMocks
    private TranslationSettingsController controller;

    @Test
    void getSettings_returnsCurrentUserSettings() {
        TranslationSettings settings = new TranslationSettings();
        settings.setConfigured(true);
        when(translationSettingsService.getCurrentUserSettings()).thenReturn(settings);

        ResponseEntity<TranslationSettings> result = controller.getSettings();

        assertEquals(HttpStatus.OK, result.getStatusCode());
        assertNotNull(result.getBody());
        assertTrue(result.getBody().isConfigured());
        verify(translationSettingsService).getCurrentUserSettings();
    }

    @Test
    void updateSettings_returnsStoredSettings() {
        UpdateTranslationSettingsRequest request = new UpdateTranslationSettingsRequest();
        request.setDeeplApiKey("key");
        TranslationSettings settings = new TranslationSettings();
        settings.setConfigured(true);
        when(translationSettingsService.updateCurrentUserSettings(request)).thenReturn(settings);

        ResponseEntity<TranslationSettings> result = controller.updateSettings(request);

        assertEquals(HttpStatus.OK, result.getStatusCode());
        assertNotNull(result.getBody());
        assertTrue(result.getBody().isConfigured());
        verify(translationSettingsService).updateCurrentUserSettings(request);
    }
}
