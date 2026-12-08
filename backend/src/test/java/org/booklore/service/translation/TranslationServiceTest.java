package org.booklore.service.translation;

import org.booklore.exception.APIException;
import org.booklore.model.dto.TranslationResponse;
import org.booklore.model.dto.TranslationSettings;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.times;

@ExtendWith(MockitoExtension.class)
class TranslationServiceTest {

    @Mock
    private TranslationSettingsService settingsService;

    @Mock
    private DeepLClient deepLClient;

    private TranslationService service;

    @BeforeEach
    void setUp() {
        service = new TranslationService(settingsService, deepLClient);
    }

    @Test
    @DisplayName("Should reject translation when no DeepL key is configured")
    void translate_whenKeyMissing_shouldReject() {
        TranslationSettings settings = new TranslationSettings();
        settings.setDeeplApiKey(null);
        when(settingsService.getCurrentUserSettings()).thenReturn(settings);

        APIException thrown = assertThrows(APIException.class,
                () -> service.translateTexts(List.of("Hello"), "RU"));

        assertEquals(400, thrown.getStatus().value());
    }

    @Test
    @DisplayName("Should reject an empty text list")
    void translate_whenTextsEmpty_shouldReject() {
        TranslationSettings settings = new TranslationSettings();
        settings.setDeeplApiKey("key");
        when(settingsService.getCurrentUserSettings()).thenReturn(settings);

        assertThrows(APIException.class, () -> service.translateTexts(List.of(), "RU"));
    }

    @Test
    @DisplayName("Should batch requests by 50 texts and keep order")
    void translate_shouldBatchByFifty() {
        TranslationSettings settings = new TranslationSettings();
        settings.setDeeplApiKey("key");
        when(settingsService.getCurrentUserSettings()).thenReturn(settings);

        List<String> texts = IntStream.range(0, 120).mapToObj(i -> "text-" + i).toList();

        when(deepLClient.translate(eq("key"), anyList(), eq("RU"))).thenAnswer(invocation -> {
            List<String> chunk = invocation.getArgument(1);
            TranslationResponse response = new TranslationResponse();
            response.setTranslations(chunk.stream().map(text -> "translated-" + text).toList());
            response.setDetectedSourceLang("EN");
            return response;
        });

        List<String> result = service.translateTexts(texts, "RU");

        assertEquals(120, result.size());
        assertEquals("translated-text-0", result.getFirst());
        assertEquals("translated-text-119", result.getLast());
        verify(deepLClient, times(3)).translate(eq("key"), anyList(), eq("RU"));
    }
}
