package org.booklore.service.translation;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.booklore.exception.ApiError;
import org.booklore.model.dto.DeepLResponse;
import org.booklore.model.dto.TranslationAlignment;
import org.booklore.model.dto.TranslationRequest;
import org.booklore.model.dto.TranslationResponse;
import org.booklore.model.entity.BookFileEntity;
import org.booklore.model.entity.TranslationCacheEntity;
import org.booklore.repository.BookFileRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

@Slf4j
@Service
@RequiredArgsConstructor
public class TranslationService {

    static final int MAX_TEXTS_PER_REQUEST = 50;
    static final int MAX_REQUEST_BYTES = 120_000;
    static final int MAX_TEXT_CHARS = 12_000;
    static final String AUTO_SOURCE_LANG = "AUTO";
    static final int MAX_TEXTS = 200;
    static final int MAX_TOTAL_TEXT_CHARS = 400_000;
    private static final String DEFAULT_TARGET_LANG = "RU";

    private final TranslationSettingsService settingsService;
    private final DeepLClient deepLClient;
    private final BookFileRepository bookFileRepository;
    private final TranslationCacheService cacheService;
    private final ObjectMapper objectMapper;

    public TranslationResponse translate(Long bookId, Long bookFileId, TranslationRequest request) {
        BookFileEntity file = bookFileRepository.findByIdWithBookAndLibraryPath(bookFileId)
                .filter(candidate -> candidate.getBook() != null
                        && bookId != null
                        && bookId.equals(candidate.getBook().getId())
                        && candidate.isBookFormat())
                .orElseThrow(() -> ApiError.BOOK_NOT_FOUND.createException(bookId));

        String apiKey = settingsService.getRequiredApiKeyForCurrentUser();

        List<String> texts = request.getTexts();
        if (texts == null || texts.isEmpty()) {
            throw ApiError.GENERIC_BAD_REQUEST.createException("Texts to translate are required.");
        }
        if (texts.stream().anyMatch(Objects::isNull)) {
            throw ApiError.GENERIC_BAD_REQUEST.createException("Texts to translate must not contain null values.");
        }
        if (texts.size() > MAX_TEXTS) {
            throw ApiError.GENERIC_BAD_REQUEST.createException("Too many texts to translate in one request.");
        }
        if (texts.stream().mapToLong(String::length).sum() > MAX_TOTAL_TEXT_CHARS) {
            throw ApiError.GENERIC_BAD_REQUEST.createException("The texts to translate are too large for one request.");
        }

        String deepLSourceLang = normalizeSourceLang(request.getSourceLang());
        String cacheSourceLang = deepLSourceLang == null ? AUTO_SOURCE_LANG : deepLSourceLang;
        String targetLang = normalizeLang(request.getTargetLang(), DEFAULT_TARGET_LANG);
        boolean aligned = request.isAlign();
        String context = normalizeContext(request.getContext());

        List<String> hashes = texts.stream().map(TranslationCacheService::hash).toList();
        Map<String, String> uniqueByHash = new LinkedHashMap<>();
        for (int index = 0; index < texts.size(); index++) {
            uniqueByHash.putIfAbsent(hashes.get(index), texts.get(index));
        }

        Map<String, TranslationCacheEntity> cached = cacheService.findCached(
                bookFileId, uniqueByHash.keySet(), cacheSourceLang, targetLang, aligned);

        Map<String, FreshTranslation> fresh = translateMisses(
                apiKey, bookFileId, uniqueByHash, cached, deepLSourceLang, cacheSourceLang, targetLang, aligned, context);

        TranslationResponse response = new TranslationResponse();
        List<TranslationResponse.Item> items = new ArrayList<>(texts.size());
        for (int index = 0; index < texts.size(); index++) {
            String hash = hashes.get(index);
            TranslationCacheEntity cacheEntry = cached.get(hash);
            TranslationResponse.Item item = new TranslationResponse.Item();
            item.setIndex(index);
            item.setSourceHash(hash);
            item.setCached(cacheEntry != null);
            if (cacheEntry != null) {
                item.setText(cacheEntry.getTranslatedText());
                item.setAlignment(readAlignment(cacheEntry.getAlignmentJson()));
            } else {
                FreshTranslation freshItem = fresh.get(hash);
                item.setText(freshItem.text());
                item.setAlignment(freshItem.alignment());
            }
            items.add(item);
        }
        response.setItems(items);
        return response;
    }

    private Map<String, FreshTranslation> translateMisses(
            String apiKey, Long bookFileId, Map<String, String> uniqueByHash,
            Map<String, TranslationCacheEntity> cached, String deepLSourceLang, String cacheSourceLang,
            String targetLang, boolean aligned, String context) {
        List<Map.Entry<String, String>> misses = uniqueByHash.entrySet().stream()
                .filter(entry -> !cached.containsKey(entry.getKey()))
                .toList();

        List<PreparedText> prepared = new ArrayList<>();
        for (Map.Entry<String, String> miss : misses) {
            List<TextPart> parts = splitText(miss.getValue(), aligned);
            for (int partIndex = 0; partIndex < parts.size(); partIndex++) {
                TextPart part = parts.get(partIndex);
                DeepLWordTagger.Tagged tagging = aligned ? DeepLWordTagger.tag(part.text()) : null;
                prepared.add(new PreparedText(miss.getKey(), partIndex, part.offset(), part.text(), tagging));
            }
        }

        Map<String, List<PartResult>> resultsByHash = new HashMap<>();
        int contextBytes = context == null ? 0 : context.getBytes(StandardCharsets.UTF_8).length;
        for (List<PreparedText> batch : batches(prepared, MAX_REQUEST_BYTES - contextBytes)) {
            List<String> requestTexts = batch.stream()
                    .map(text -> text.tagging() != null ? text.tagging().xml() : text.text())
                    .toList();

            DeepLResponse deepLResponse = deepLClient.translate(
                    apiKey, requestTexts, deepLSourceLang, targetLang, aligned, context);
            List<DeepLResponse.Translation> translations = deepLResponse.getTranslations();
            if (translations.size() != batch.size()) {
                throw ApiError.INTERNAL_SERVER_ERROR.createException("DeepL returned an unexpected number of translations.");
            }

            for (int offset = 0; offset < translations.size(); offset++) {
                PreparedText preparedText = batch.get(offset);
                String rawText = translations.get(offset).getText();
                TranslationAlignment alignment = preparedText.tagging() != null
                        ? DeepLAlignmentParser.parse(rawText, preparedText.tagging().words())
                        : null;
                String translatedText = alignment != null ? plainText(alignment) : rawText;
                resultsByHash.computeIfAbsent(preparedText.hash(), key -> new ArrayList<>())
                        .add(new PartResult(preparedText.partIndex(), preparedText.offset(), translatedText, alignment));
            }
        }

        Map<String, FreshTranslation> fresh = new HashMap<>();
        for (Map.Entry<String, String> miss : misses) {
            List<PartResult> parts = resultsByHash.getOrDefault(miss.getKey(), List.of());
            if (parts.isEmpty()) {
                throw ApiError.INTERNAL_SERVER_ERROR.createException("DeepL returned no translation for a text.");
            }
            List<PartResult> ordered = new ArrayList<>(parts);
            ordered.sort(java.util.Comparator.comparingInt(PartResult::partIndex));
            FreshTranslation merged = mergeParts(ordered);
            fresh.put(miss.getKey(), merged);
            try {
                cacheService.save(bookFileId, miss.getKey(), cacheSourceLang, targetLang, aligned,
                        miss.getValue(), merged.text(), writeAlignment(merged.alignment()));
            } catch (DataIntegrityViolationException e) {
                log.debug("Translation cache entry already exists for hash {}", miss.getKey());
            }
        }
        return fresh;
    }

    private List<List<PreparedText>> batches(List<PreparedText> texts, int maxRequestBytes) {
        List<List<PreparedText>> batches = new ArrayList<>();
        List<PreparedText> current = new ArrayList<>();
        int bytes = 0;
        for (PreparedText text : texts) {
            int length = requestLength(text);
            if (!current.isEmpty()
                    && (current.size() == MAX_TEXTS_PER_REQUEST || bytes + length > maxRequestBytes)) {
                batches.add(current);
                current = new ArrayList<>();
                bytes = 0;
            }
            current.add(text);
            bytes += length;
        }
        if (!current.isEmpty()) {
            batches.add(current);
        }
        return batches;
    }

    private int requestLength(PreparedText text) {
        String payload = text.tagging() != null ? text.tagging().xml() : text.text();
        int bytes = payload.getBytes(StandardCharsets.UTF_8).length;
        int escaping = 0;
        for (int index = 0; index < payload.length(); index++) {
            char character = payload.charAt(index);
            if (character == '"' || character == '\\' || character < 0x20) {
                escaping++;
            }
        }
        return bytes + escaping + 10;
    }

    static List<TextPart> splitText(String text, boolean aligned) {
        if (text.length() <= MAX_TEXT_CHARS) {
            return List.of(new TextPart(0, text));
        }
        List<TextPart> parts = new ArrayList<>();
        splitRecursive(text, 0, MAX_TEXT_CHARS, aligned, parts);
        return parts;
    }

    private static void splitRecursive(
            String text, int baseOffset, int maxChars, boolean aligned, List<TextPart> parts) {
        int cursor = 0;
        while (cursor < text.length()) {
            int limit = Math.min(cursor + maxChars, text.length());
            int end = limit >= text.length() ? text.length() : splitPoint(text, cursor, limit);
            int contentStart = cursor;
            while (contentStart < end && Character.isWhitespace(text.charAt(contentStart))) {
                contentStart++;
            }
            int contentEnd = end;
            while (contentEnd > contentStart && Character.isWhitespace(text.charAt(contentEnd - 1))) {
                contentEnd--;
            }
            if (contentEnd > contentStart) {
                String part = text.substring(contentStart, contentEnd);
                if (aligned && part.length() > 1
                        && requestBytes(DeepLWordTagger.tag(part)) > MAX_REQUEST_BYTES) {
                    splitRecursive(part, baseOffset + contentStart, Math.max(1, part.length() / 2), true, parts);
                } else {
                    parts.add(new TextPart(baseOffset + contentStart, part));
                }
            }
            cursor = end;
        }
    }

    private static int requestBytes(DeepLWordTagger.Tagged tagged) {
        String payload = tagged.xml();
        int bytes = payload.getBytes(StandardCharsets.UTF_8).length;
        int escaping = 0;
        for (int index = 0; index < payload.length(); index++) {
            char character = payload.charAt(index);
            if (character == '"' || character == '\\' || character < 0x20) {
                escaping++;
            }
        }
        return bytes + escaping + 10;
    }

    private static int splitPoint(String text, int start, int limit) {
        for (int index = limit; index > start; index--) {
            if (Character.isWhitespace(text.charAt(index - 1))) {
                return index;
            }
        }
        return limit;
    }

    private FreshTranslation mergeParts(List<PartResult> parts) {
        if (parts.size() == 1) {
            PartResult only = parts.getFirst();
            return new FreshTranslation(only.text(), only.alignment());
        }

        boolean aligned = parts.stream().anyMatch(part -> part.alignment() != null);
        TranslationAlignment merged = aligned ? new TranslationAlignment() : null;
        StringBuilder text = new StringBuilder();
        int idOffset = 0;

        for (int index = 0; index < parts.size(); index++) {
            PartResult part = parts.get(index);
            if (index > 0) {
                text.append(' ');
                if (merged != null) {
                    merged.getSegments().add(segment(" ", null));
                }
            }
            text.append(part.text());

            TranslationAlignment partAlignment = part.alignment();
            if (merged == null || partAlignment == null) {
                continue;
            }
            int nextId = 0;
            for (TranslationAlignment.SourceWord word : partAlignment.getSourceWords()) {
                TranslationAlignment.SourceWord shifted = new TranslationAlignment.SourceWord();
                shifted.setId(word.getId() + idOffset);
                shifted.setStart(word.getStart() + part.offset());
                shifted.setEnd(word.getEnd() + part.offset());
                shifted.setText(word.getText());
                merged.getSourceWords().add(shifted);
                nextId = Math.max(nextId, word.getId() + 1);
            }
            for (TranslationAlignment.Segment source : partAlignment.getSegments()) {
                merged.getSegments().add(segment(source.getText(),
                        source.getSourceId() == null ? null : source.getSourceId() + idOffset));
            }
            idOffset += nextId;
        }

        return new FreshTranslation(text.toString(), merged);
    }

    private static TranslationAlignment.Segment segment(String text, Integer sourceId) {
        TranslationAlignment.Segment segment = new TranslationAlignment.Segment();
        segment.setText(text);
        segment.setSourceId(sourceId);
        return segment;
    }

    private String plainText(TranslationAlignment alignment) {
        return alignment.getSegments().stream()
                .map(TranslationAlignment.Segment::getText)
                .reduce("", String::concat);
    }

    private String writeAlignment(TranslationAlignment alignment) {
        if (alignment == null) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(alignment);
        } catch (JacksonException e) {
            throw ApiError.INTERNAL_SERVER_ERROR.createException("Could not serialize translation alignment.");
        }
    }

    private TranslationAlignment readAlignment(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readValue(json, TranslationAlignment.class);
        } catch (JacksonException e) {
            return null;
        }
    }

    record TextPart(int offset, String text) {
    }

    private record PreparedText(
            String hash, int partIndex, int offset, String text, DeepLWordTagger.Tagged tagging) {
    }

    private record PartResult(int partIndex, int offset, String text, TranslationAlignment alignment) {
    }

    private record FreshTranslation(String text, TranslationAlignment alignment) {
    }

    private String normalizeContext(String context) {
        return context == null || context.isBlank() ? null : context.trim();
    }

    private String normalizeSourceLang(String lang) {
        return lang == null || lang.isBlank() ? null : lang.trim().toUpperCase();
    }

    private String normalizeLang(String lang, String fallback) {
        return lang == null || lang.isBlank() ? fallback : lang.trim().toUpperCase();
    }
}
