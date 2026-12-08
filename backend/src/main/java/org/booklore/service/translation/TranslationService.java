package org.booklore.service.translation;

import lombok.RequiredArgsConstructor;
import org.booklore.exception.ApiError;
import org.booklore.model.dto.TranslationResponse;
import org.booklore.model.dto.TranslationSettings;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

@Service
@RequiredArgsConstructor
public class TranslationService {

    static final int MAX_TEXTS_PER_REQUEST = 50;
    private static final String DEFAULT_TARGET_LANG = "RU";

    private final TranslationSettingsService settingsService;
    private final DeepLClient deepLClient;

    public List<String> translateTexts(List<String> texts, String targetLang) {
        TranslationSettings settings = settingsService.getCurrentUserSettings();
        String apiKey = settings.getDeeplApiKey();
        if (apiKey == null || apiKey.isBlank()) {
            throw ApiError.GENERIC_BAD_REQUEST.createException("DeepL API key is not configured.");
        }
        if (texts == null || texts.isEmpty()) {
            throw ApiError.GENERIC_BAD_REQUEST.createException("Texts to translate are required.");
        }

        String lang = targetLang == null || targetLang.isBlank() ? DEFAULT_TARGET_LANG : targetLang.toUpperCase();
        List<String> translations = new ArrayList<>(texts.size());

        for (int start = 0; start < texts.size(); start += MAX_TEXTS_PER_REQUEST) {
            int end = Math.min(start + MAX_TEXTS_PER_REQUEST, texts.size());
            TranslationResponse response = deepLClient.translate(apiKey, texts.subList(start, end), lang);
            translations.addAll(response.getTranslations());
        }

        return translations;
    }
}
