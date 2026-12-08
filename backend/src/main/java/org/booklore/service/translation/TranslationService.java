package org.booklore.service.translation;

import lombok.RequiredArgsConstructor;
import org.booklore.exception.ApiError;
import org.booklore.model.dto.DeepLResponse;
import org.booklore.model.dto.TranslationRequest;
import org.booklore.model.dto.TranslationResponse;
import org.booklore.model.entity.BookFileEntity;
import org.booklore.model.enums.BookFileType;
import org.booklore.repository.BookFileRepository;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

@Service
@RequiredArgsConstructor
public class TranslationService {

    static final int MAX_TEXTS_PER_REQUEST = 50;
    private static final String DEFAULT_SOURCE_LANG = "EN";
    private static final String DEFAULT_TARGET_LANG = "RU";

    private final TranslationSettingsService settingsService;
    private final DeepLClient deepLClient;
    private final BookFileRepository bookFileRepository;

    public TranslationResponse translate(Long bookId, Long bookFileId, TranslationRequest request) {
        BookFileEntity file = bookFileRepository.findByIdWithBookAndLibraryPath(bookFileId)
                .filter(candidate -> candidate.getBook() != null
                        && bookId != null
                        && bookId.equals(candidate.getBook().getId())
                        && candidate.isBookFormat()
                        && candidate.getBookType() == BookFileType.EPUB)
                .orElseThrow(() -> ApiError.BOOK_NOT_FOUND.createException(bookId));

        String apiKey = settingsService.getRequiredApiKeyForCurrentUser();

        List<String> texts = request.getTexts();
        if (texts == null || texts.isEmpty()) {
            throw ApiError.GENERIC_BAD_REQUEST.createException("Texts to translate are required.");
        }

        String sourceLang = normalizeLang(request.getSourceLang(), DEFAULT_SOURCE_LANG);
        String targetLang = normalizeLang(request.getTargetLang(), DEFAULT_TARGET_LANG);

        TranslationResponse response = new TranslationResponse();
        List<TranslationResponse.Item> items = new ArrayList<>(texts.size());

        for (int start = 0; start < texts.size(); start += MAX_TEXTS_PER_REQUEST) {
            int end = Math.min(start + MAX_TEXTS_PER_REQUEST, texts.size());
            List<String> chunk = texts.subList(start, end);
            DeepLResponse deepLResponse = deepLClient.translate(apiKey, chunk, sourceLang, targetLang, request.isAlign());

            List<DeepLResponse.Translation> translations = deepLResponse.getTranslations();
            if (translations.size() != chunk.size()) {
                throw ApiError.INTERNAL_SERVER_ERROR.createException("DeepL returned an unexpected number of translations.");
            }

            for (int offset = 0; offset < translations.size(); offset++) {
                TranslationResponse.Item item = new TranslationResponse.Item();
                item.setIndex(start + offset);
                item.setText(translations.get(offset).getText());
                items.add(item);
            }
        }

        response.setItems(items);
        return response;
    }

    private String normalizeLang(String lang, String fallback) {
        return lang == null || lang.isBlank() ? fallback : lang.trim().toUpperCase();
    }
}
