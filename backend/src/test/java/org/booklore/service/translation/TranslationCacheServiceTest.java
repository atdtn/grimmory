package org.booklore.service.translation;

import org.booklore.model.entity.TranslationCacheEntity;
import org.booklore.repository.TranslationCacheRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TranslationCacheServiceTest {

    @Mock
    private TranslationCacheRepository repository;

    private TranslationCacheService service;

    @BeforeEach
    void setUp() {
        service = new TranslationCacheService(repository);
    }

    @Test
    @DisplayName("Should hash UTF-8 text with SHA-256")
    void hash_shouldReturnStableSha256() {
        String hash = TranslationCacheService.hash("Hello");

        assertEquals(64, hash.length());
        assertEquals(hash, TranslationCacheService.hash("Hello"));
        assertNotEquals(hash, TranslationCacheService.hash("Hello!"));
    }

    @Test
    @DisplayName("Should return cached entries keyed by source hash")
    void findCached_shouldKeyBySourceHash() {
        TranslationCacheEntity entity = TranslationCacheEntity.builder()
                .sourceHash("abc")
                .translatedText("Привет")
                .build();
        when(repository.findByBookFileIdAndSourceHashInAndSourceLangAndTargetLangAndAligned(
                10L, List.of("abc"), "EN", "RU", false)).thenReturn(List.of(entity));

        Map<String, TranslationCacheEntity> cached = service.findCached(10L, List.of("abc"), "EN", "RU", false);

        assertEquals("Привет", cached.get("abc").getTranslatedText());
    }

    @Test
    @DisplayName("Should persist a new translation entry")
    void save_shouldPersistEntry() {
        when(repository.findByBookFileIdAndSourceHashAndSourceLangAndTargetLangAndAligned(
                10L, "abc", "EN", "RU", false)).thenReturn(Optional.empty());
        when(repository.save(any(TranslationCacheEntity.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        service.save(10L, "abc", "EN", "RU", false, "Hello", "Привет", null);

        ArgumentCaptor<TranslationCacheEntity> captor = ArgumentCaptor.forClass(TranslationCacheEntity.class);
        verify(repository).save(captor.capture());
        assertEquals("Привет", captor.getValue().getTranslatedText());
        assertEquals("Hello", captor.getValue().getSourceText());
        assertTrue(captor.getValue().isAligned() == false);
    }
}
