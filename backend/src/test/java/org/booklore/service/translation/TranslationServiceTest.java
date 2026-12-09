package org.booklore.service.translation;

import org.booklore.exception.APIException;
import org.booklore.model.dto.DeepLResponse;
import org.booklore.model.dto.TranslationRequest;
import org.booklore.model.dto.TranslationResponse;
import org.booklore.model.entity.BookEntity;
import org.booklore.model.entity.BookFileEntity;
import org.booklore.model.entity.TranslationCacheEntity;
import org.booklore.model.enums.BookFileType;
import org.booklore.repository.BookFileRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TranslationServiceTest {

    @Mock
    private TranslationSettingsService settingsService;

    @Mock
    private DeepLClient deepLClient;

    @Mock
    private BookFileRepository bookFileRepository;

    @Mock
    private TranslationCacheService cacheService;

    private TranslationService service;

    @BeforeEach
    void setUp() {
        service = new TranslationService(settingsService, deepLClient, bookFileRepository, cacheService, tools.jackson.databind.json.JsonMapper.builder().build());
    }

    private BookFileEntity epubFile(Long bookId) {
        return bookFile(bookId, BookFileType.EPUB);
    }

    private BookFileEntity bookFile(Long bookId, BookFileType type) {
        BookEntity book = new BookEntity();
        book.setId(bookId);
        return BookFileEntity.builder()
                .id(10L)
                .book(book)
                .isBookFormat(true)
                .bookType(type)
                .build();
    }

    @Test
    @DisplayName("Should reject translation when no DeepL key is configured")
    void translate_whenKeyMissing_shouldReject() {
        when(bookFileRepository.findByIdWithBookAndLibraryPath(10L)).thenReturn(Optional.of(epubFile(1L)));
        when(settingsService.getRequiredApiKeyForCurrentUser())
                .thenThrow(new APIException("DeepL API key is not configured.", org.springframework.http.HttpStatus.BAD_REQUEST));

        APIException thrown = assertThrows(APIException.class,
                () -> service.translate(1L, 10L, request(List.of("Hello"))));

        assertEquals(400, thrown.getStatus().value());
    }

    @Test
    @DisplayName("Should reject a file that does not belong to the requested book")
    void translate_whenFileBelongsToAnotherBook_shouldReject() {
        when(bookFileRepository.findByIdWithBookAndLibraryPath(10L)).thenReturn(Optional.of(epubFile(2L)));

        assertThrows(APIException.class, () -> service.translate(1L, 10L, request(List.of("Hello"))));
    }

    @Test
    @DisplayName("Should translate book formats other than EPUB")
    void translate_whenFileIsFb2_shouldTranslate() {
        when(bookFileRepository.findByIdWithBookAndLibraryPath(10L))
                .thenReturn(Optional.of(bookFile(1L, BookFileType.FB2)));
        when(settingsService.getRequiredApiKeyForCurrentUser()).thenReturn("key");
        when(deepLClient.translate(eq("key"), anyList(), eq((String) null), eq("RU"), anyBoolean(), nullable(String.class)))
                .thenAnswer(invocation -> echoResponse(invocation.getArgument(1)));

        TranslationResponse result = service.translate(1L, 10L, request(List.of("Hello")));

        assertEquals("Hello", result.getItems().getFirst().getText());
    }

    @Test
    @DisplayName("Should reject a file that is not a book format")
    void translate_whenFileIsNotABookFormat_shouldReject() {
        BookFileEntity file = epubFile(1L);
        file.setBookFormat(false);
        when(bookFileRepository.findByIdWithBookAndLibraryPath(10L)).thenReturn(Optional.of(file));

        assertThrows(APIException.class, () -> service.translate(1L, 10L, request(List.of("Hello"))));
    }

    @Test
    @DisplayName("Should reject a text list containing nulls instead of failing with NPE")
    void translate_whenTextsContainNull_shouldReject() {
        when(bookFileRepository.findByIdWithBookAndLibraryPath(10L)).thenReturn(Optional.of(epubFile(1L)));
        when(settingsService.getRequiredApiKeyForCurrentUser()).thenReturn("key");

        APIException thrown = assertThrows(APIException.class,
                () -> service.translate(1L, 10L, request(java.util.Arrays.asList("Hello", null))));

        assertEquals(400, thrown.getStatus().value());
    }

    @Test
    @DisplayName("Should reject more texts than the request limit")
    void translate_whenTooManyTexts_shouldReject() {
        when(bookFileRepository.findByIdWithBookAndLibraryPath(10L)).thenReturn(Optional.of(epubFile(1L)));
        when(settingsService.getRequiredApiKeyForCurrentUser()).thenReturn("key");

        List<String> texts = IntStream.range(0, 201).mapToObj(i -> "text-" + i).toList();

        APIException thrown = assertThrows(APIException.class, () -> service.translate(1L, 10L, request(texts)));

        assertEquals(400, thrown.getStatus().value());
    }

    @Test
    @DisplayName("Should reject a request whose total text length is too large")
    void translate_whenTotalTextLengthTooLarge_shouldReject() {
        when(bookFileRepository.findByIdWithBookAndLibraryPath(10L)).thenReturn(Optional.of(epubFile(1L)));
        when(settingsService.getRequiredApiKeyForCurrentUser()).thenReturn("key");

        List<String> texts = List.of("a".repeat(200_001), "b".repeat(200_001));

        APIException thrown = assertThrows(APIException.class, () -> service.translate(1L, 10L, request(texts)));

        assertEquals(400, thrown.getStatus().value());
    }

    @Test
    @DisplayName("Should reject an empty text list")
    void translate_whenTextsEmpty_shouldReject() {
        when(bookFileRepository.findByIdWithBookAndLibraryPath(10L)).thenReturn(Optional.of(epubFile(1L)));
        when(settingsService.getRequiredApiKeyForCurrentUser()).thenReturn("key");

        assertThrows(APIException.class, () -> service.translate(1L, 10L, request(List.of())));
    }

    @Test
    @DisplayName("Should batch requests by 50 texts and keep indexes")
    void translate_shouldBatchByFifty() {
        when(bookFileRepository.findByIdWithBookAndLibraryPath(10L)).thenReturn(Optional.of(epubFile(1L)));
        when(settingsService.getRequiredApiKeyForCurrentUser()).thenReturn("key");

        List<String> texts = IntStream.range(0, 120).mapToObj(i -> "text-" + i).toList();

        when(deepLClient.translate(eq("key"), anyList(), eq((String) null), eq("RU"), anyBoolean(), nullable(String.class))).thenAnswer(invocation -> {
            List<String> chunk = invocation.getArgument(1);
            DeepLResponse response = new DeepLResponse();
            response.setTranslations(chunk.stream().map(text -> {
                DeepLResponse.Translation translation = new DeepLResponse.Translation();
                translation.setText("translated-" + text);
                return translation;
            }).toList());
            return response;
        });

        TranslationResponse result = service.translate(1L, 10L, request(texts));

        assertEquals(120, result.getItems().size());
        assertEquals(0, result.getItems().getFirst().getIndex());
        assertEquals("translated-text-0", result.getItems().getFirst().getText());
        assertEquals(119, result.getItems().getLast().getIndex());
        verify(deepLClient, times(3)).translate(eq("key"), anyList(), eq((String) null), eq("RU"), anyBoolean(), nullable(String.class));
    }

    @Test
    @DisplayName("Should serve fully cached batches without calling DeepL")
    void translate_whenFullyCached_shouldSkipDeepL() {
        when(bookFileRepository.findByIdWithBookAndLibraryPath(10L)).thenReturn(Optional.of(epubFile(1L)));
        when(settingsService.getRequiredApiKeyForCurrentUser()).thenReturn("key");

        String hash = TranslationCacheService.hash("Hello");
        TranslationCacheEntity cached = TranslationCacheEntity.builder()
                .sourceHash(hash)
                .translatedText("Привет")
                .build();
        when(cacheService.findCached(eq(10L), anyCollection(), eq("AUTO"), eq("RU"), eq(false)))
                .thenReturn(java.util.Map.of(hash, cached));

        TranslationResponse result = service.translate(1L, 10L, request(List.of("Hello")));

        assertEquals("Привет", result.getItems().getFirst().getText());
        assertEquals(true, result.getItems().getFirst().isCached());
        verifyNoInteractions(deepLClient);
    }

    @Test
    @DisplayName("Should translate duplicate texts once and reuse the result")
    void translate_whenTextsDuplicate_shouldCallDeepLOnce() {
        when(bookFileRepository.findByIdWithBookAndLibraryPath(10L)).thenReturn(Optional.of(epubFile(1L)));
        when(settingsService.getRequiredApiKeyForCurrentUser()).thenReturn("key");

        when(deepLClient.translate(eq("key"), anyList(), eq((String) null), eq("RU"), anyBoolean(), nullable(String.class))).thenAnswer(invocation -> {
            List<String> chunk = invocation.getArgument(1);
            DeepLResponse response = new DeepLResponse();
            response.setTranslations(chunk.stream().map(text -> {
                DeepLResponse.Translation translation = new DeepLResponse.Translation();
                translation.setText("translated-" + text);
                return translation;
            }).toList());
            return response;
        });

        TranslationResponse result = service.translate(1L, 10L, request(List.of("Hello", "Hello")));

        assertEquals(2, result.getItems().size());
        assertEquals("translated-Hello", result.getItems().get(0).getText());
        assertEquals("translated-Hello", result.getItems().get(1).getText());
        verify(deepLClient, times(1)).translate(eq("key"), anyList(), eq((String) null), eq("RU"), anyBoolean(), nullable(String.class));
        verify(cacheService, times(1)).save(eq(10L), anyString(), eq("AUTO"), eq("RU"), eq(false), eq("Hello"), eq("translated-Hello"), eq(null));
    }

    @Test
    @DisplayName("Should split texts longer than the DeepL text budget and merge the alignment")
    void translate_whenTextExceedsTextBudget_shouldSplitAndMergeAlignment() {
        when(bookFileRepository.findByIdWithBookAndLibraryPath(10L)).thenReturn(Optional.of(epubFile(1L)));
        when(settingsService.getRequiredApiKeyForCurrentUser()).thenReturn("key");

        String longText = IntStream.range(0, 6000)
                .mapToObj(i -> "word" + i)
                .collect(java.util.stream.Collectors.joining(" "));
        TranslationRequest request = request(List.of(longText));
        request.setAlign(true);

        List<List<String>> sentBatches = new java.util.ArrayList<>();
        when(deepLClient.translate(eq("key"), anyList(), eq((String) null), eq("RU"), eq(true), nullable(String.class))).thenAnswer(invocation -> {
            List<String> chunk = invocation.getArgument(1);
            sentBatches.add(List.copyOf(chunk));
            return echoResponse(chunk);
        });

        TranslationResponse result = service.translate(1L, 10L, request);

        TranslationResponse.Item item = result.getItems().getFirst();
        assertEquals(longText, item.getText());
        assertNotNull(item.getAlignment());
        assertEquals(6000, item.getAlignment().getSourceWords().size());
        assertEquals(longText.length(), item.getAlignment().getSourceWords().getLast().getEnd());
        assertEquals(6000, item.getAlignment().getSourceWords().stream()
                .map(org.booklore.model.dto.TranslationAlignment.SourceWord::getId).distinct().count());
        assertTrue(sentBatches.stream().mapToInt(List::size).sum() >= 2,
                "a text over the budget must be split");
        sentBatches.forEach(batch -> batch.forEach(text -> assertTrue(
                text.getBytes(StandardCharsets.UTF_8).length + 10 <= 120_000,
                "no single DeepL text may exceed the request budget")));
    }

    @Test
    @DisplayName("Should stop a batch before the request byte budget is exceeded")
    void translate_shouldBatchByRequestBudget() {
        when(bookFileRepository.findByIdWithBookAndLibraryPath(10L)).thenReturn(Optional.of(epubFile(1L)));
        when(settingsService.getRequiredApiKeyForCurrentUser()).thenReturn("key");

        List<String> texts = IntStream.range(0, 20)
                .mapToObj(i -> "text" + i + " " + "a".repeat(8000))
                .toList();

        List<List<String>> sentBatches = new java.util.ArrayList<>();
        when(deepLClient.translate(eq("key"), anyList(), eq((String) null), eq("RU"), eq(false), nullable(String.class))).thenAnswer(invocation -> {
            List<String> chunk = invocation.getArgument(1);
            sentBatches.add(List.copyOf(chunk));
            return echoResponse(chunk);
        });

        TranslationResponse result = service.translate(1L, 10L, request(texts));

        assertEquals(20, result.getItems().size());
        assertEquals(2, sentBatches.size());
        assertEquals(20, sentBatches.stream().mapToInt(List::size).sum());
        sentBatches.forEach(batch -> assertTrue(
                batch.stream().mapToInt(text -> text.getBytes(StandardCharsets.UTF_8).length + 10).sum() <= 120_000,
                "batch must respect the request budget"));
    }

    @Test
    @DisplayName("Should forward trimmed context to DeepL and shrink the batch budget by its size")
    void translate_withContext_shouldForwardContextAndReserveBudget() {
        when(bookFileRepository.findByIdWithBookAndLibraryPath(10L)).thenReturn(Optional.of(epubFile(1L)));
        when(settingsService.getRequiredApiKeyForCurrentUser()).thenReturn("key");

        List<String> texts = IntStream.range(0, 15)
                .mapToObj(i -> "text" + i + " " + "a".repeat(7900))
                .toList();
        TranslationRequest request = request(texts);
        request.setContext("  " + "c".repeat(2000) + "  ");

        List<Integer> batchSizes = new java.util.ArrayList<>();
        when(deepLClient.translate(eq("key"), anyList(), eq((String) null), eq("RU"), eq(false), eq("c".repeat(2000))))
                .thenAnswer(invocation -> {
                    List<String> chunk = invocation.getArgument(1);
                    batchSizes.add(chunk.size());
                    return echoResponse(chunk);
                });

        service.translate(1L, 10L, request);

        // 15 texts take ~118.7 KB: they fit the 120 KB budget alone, but not once 2 KB of context is reserved.
        assertEquals(List.of(14, 1), batchSizes);
    }

    @Test
    @DisplayName("Should still return translations when a concurrent cache insert wins the race")
    void translate_whenCacheSaveLosesRace_shouldStillReturnTranslations() {
        when(bookFileRepository.findByIdWithBookAndLibraryPath(10L)).thenReturn(Optional.of(epubFile(1L)));
        when(settingsService.getRequiredApiKeyForCurrentUser()).thenReturn("key");
        when(deepLClient.translate(eq("key"), anyList(), eq((String) null), eq("RU"), anyBoolean(), nullable(String.class)))
                .thenAnswer(invocation -> echoResponse(invocation.getArgument(1)));
        doThrow(new DataIntegrityViolationException("duplicate"))
                .when(cacheService).save(anyLong(), anyString(), anyString(), anyString(), anyBoolean(),
                        anyString(), anyString(), any());

        TranslationResponse result = service.translate(1L, 10L, request(List.of("Hello")));

        assertEquals("Hello", result.getItems().getFirst().getText());
    }

    @Test
    @DisplayName("Should cache auto-detected source language as AUTO while letting DeepL detect it")
    void translate_whenSourceLangMissing_shouldUseAutoCacheKey() {
        when(bookFileRepository.findByIdWithBookAndLibraryPath(10L)).thenReturn(Optional.of(epubFile(1L)));
        when(settingsService.getRequiredApiKeyForCurrentUser()).thenReturn("key");
        when(deepLClient.translate(eq("key"), anyList(), eq((String) null), eq("RU"), anyBoolean(), nullable(String.class)))
                .thenAnswer(invocation -> echoResponse(invocation.getArgument(1)));

        TranslationResponse result = service.translate(1L, 10L, request(List.of("Hello")));

        assertEquals("Hello", result.getItems().getFirst().getText());
        verify(cacheService).findCached(eq(10L), anyCollection(), eq("AUTO"), eq("RU"), eq(false));
        verify(cacheService).save(eq(10L), anyString(), eq("AUTO"), eq("RU"), eq(false),
                eq("Hello"), eq("Hello"), eq(null));
    }

    @Test
    @DisplayName("Should keep DeepL batches under the UTF-8 request budget")
    void translate_shouldBatchByUtf8Bytes() {
        when(bookFileRepository.findByIdWithBookAndLibraryPath(10L)).thenReturn(Optional.of(epubFile(1L)));
        when(settingsService.getRequiredApiKeyForCurrentUser()).thenReturn("key");

        List<String> texts = IntStream.range(0, 50)
                .mapToObj(i -> "汉".repeat(2000) + i)
                .toList();

        List<List<String>> sentBatches = new java.util.ArrayList<>();
        when(deepLClient.translate(eq("key"), anyList(), eq((String) null), eq("RU"), eq(false), nullable(String.class))).thenAnswer(invocation -> {
            List<String> chunk = invocation.getArgument(1);
            sentBatches.add(List.copyOf(chunk));
            return echoResponse(chunk);
        });

        TranslationResponse result = service.translate(1L, 10L, request(texts));

        assertEquals(50, result.getItems().size());
        assertTrue(sentBatches.size() > 1, "multibyte texts must be split across requests");
        sentBatches.forEach(batch -> {
            long bytes = batch.stream()
                    .mapToLong(text -> text.getBytes(StandardCharsets.UTF_8).length + 10L)
                    .sum();
            assertTrue(bytes < 128 * 1024, "batch must stay under the DeepL request limit");
        });
    }

    private DeepLResponse echoResponse(List<String> chunk) {
        DeepLResponse response = new DeepLResponse();
        response.setTranslations(chunk.stream().map(text -> {
            DeepLResponse.Translation translation = new DeepLResponse.Translation();
            translation.setText(text);
            return translation;
        }).toList());
        return response;
    }

    private TranslationRequest request(List<String> texts) {
        TranslationRequest request = new TranslationRequest();
        request.setTexts(texts);
        return request;
    }
}
