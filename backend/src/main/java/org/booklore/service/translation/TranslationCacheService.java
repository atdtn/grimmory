package org.booklore.service.translation;

import lombok.RequiredArgsConstructor;
import org.booklore.model.entity.TranslationCacheEntity;
import org.booklore.repository.TranslationCacheRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.Collection;
import java.util.HexFormat;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class TranslationCacheService {

    private final TranslationCacheRepository repository;

    public static String hash(String text) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }

    @Transactional(readOnly = true)
    public Map<String, TranslationCacheEntity> findCached(
            Long bookFileId, Collection<String> hashes, String sourceLang, String targetLang, boolean aligned) {
        if (hashes.isEmpty()) {
            return Map.of();
        }
        return repository.findByBookFileIdAndSourceHashInAndSourceLangAndTargetLangAndAligned(
                        bookFileId, hashes, sourceLang, targetLang, aligned)
                .stream()
                .collect(Collectors.toMap(TranslationCacheEntity::getSourceHash, Function.identity(), (a, b) -> a));
    }

    @Transactional
    public TranslationCacheEntity save(
            Long bookFileId, String sourceHash, String sourceLang, String targetLang, boolean aligned,
            String sourceText, String translatedText, String alignmentJson) {
        return repository
                .findByBookFileIdAndSourceHashAndSourceLangAndTargetLangAndAligned(
                        bookFileId, sourceHash, sourceLang, targetLang, aligned)
                .orElseGet(() -> repository.save(TranslationCacheEntity.builder()
                        .bookFileId(bookFileId)
                        .sourceHash(sourceHash)
                        .sourceLang(sourceLang)
                        .targetLang(targetLang)
                        .aligned(aligned)
                        .sourceText(sourceText)
                        .translatedText(translatedText)
                        .alignmentJson(alignmentJson)
                        .createdAt(Instant.now())
                        .build()));
    }
}
