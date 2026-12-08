package org.booklore.service.translation;

import lombok.RequiredArgsConstructor;
import org.booklore.exception.ApiError;
import org.booklore.model.dto.DeepLResponse;
import org.booklore.model.dto.TranslationRequest;
import org.booklore.model.dto.TranslationResponse;
import org.booklore.model.entity.BookFileEntity;
import org.booklore.model.entity.TranslationCacheEntity;
import org.booklore.model.enums.BookFileType;
import org.booklore.repository.BookFileRepository;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class TranslationService {

    static final int MAX_TEXTS_PER_REQUEST = 50;
    private static final String DEFAULT_SOURCE_LANG = "EN";
    private static final String DEFAULT_TARGET_LANG = "RU";

    private final TranslationSettingsService settingsService;
    private final DeepLClient deepLClient;
    private final BookFileRepository bookFileRepository;
    private final TranslationCacheService cacheService;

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
        boolean aligned = request.isAlign();

        List<String> hashes = texts.stream().map(TranslationCacheService::hash).toList();
        Map<String, String> uniqueByHash = new LinkedHashMap<>();
        for (int index = 0; index < texts.size(); index++) {
            uniqueByHash.putIfAbsent(hashes.get(index), texts.get(index));
        }

        Map<String, TranslationCacheEntity> cached = cacheService.findCached(
                bookFileId, uniqueByHash.keySet(), sourceLang, targetLang, aligned);

        Map<String, String> fresh = translateMisses(
                apiKey, bookFileId, uniqueByHash, cached, sourceLang, targetLang, aligned);

        TranslationResponse response = new TranslationResponse();
        List<TranslationResponse.Item> items = new ArrayList<>(texts.size());
        for (int index = 0; index < texts.size(); index++) {
            String hash = hashes.get(index);
            TranslationCacheEntity cacheEntry = cached.get(hash);
            TranslationResponse.Item item = new TranslationResponse.Item();
            item.setIndex(index);
            item.setSourceHash(hash);
            item.setCached(cacheEntry != null);
            item.setText(cacheEntry != null ? cacheEntry.getTranslatedText() : fresh.get(hash));
            items.add(item);
        }
        response.setItems(items);
        return response;
    }

    private Map<String, String> translateMisses(
            String apiKey, Long bookFileId, Map<String, String> uniqueByHash,
            Map<String, TranslationCacheEntity> cached, String sourceLang, String targetLang, boolean aligned) {
        List<Map.Entry<String, String>> misses = uniqueByHash.entrySet().stream()
                .filter(entry -> !cached.containsKey(entry.getKey()))
                .toList();

        Map<String, String> fresh = new HashMap<>();
        for (int start = 0; start < misses.size(); start += MAX_TEXTS_PER_REQUEST) {
            int end = Math.min(start + MAX_TEXTS_PER_REQUEST, misses.size());
            List<Map.Entry<String, String>> chunk = misses.subList(start, end);
            List<String> chunkTexts = chunk.stream().map(Map.Entry::getValue).toList();

            DeepLResponse deepLResponse = deepLClient.translate(apiKey, chunkTexts, sourceLang, targetLang, aligned);
            List<DeepLResponse.Translation> translations = deepLResponse.getTranslations();
            if (translations.size() != chunkTexts.size()) {
                throw ApiError.INTERNAL_SERVER_ERROR.createException("DeepL returned an unexpected number of translations.");
            }

            for (int offset = 0; offset < translations.size(); offset++) {
                String translatedText = translations.get(offset).getText();
                Map.Entry<String, String> miss = chunk.get(offset);
                fresh.put(miss.getKey(), translatedText);
                cacheService.save(bookFileId, miss.getKey(), sourceLang, targetLang, aligned,
                        miss.getValue(), translatedText, null);
            }
        }
        return fresh;
    }

    private String normalizeLang(String lang, String fallback) {
        return lang == null || lang.isBlank() ? fallback : lang.trim().toUpperCase();
    }
}
