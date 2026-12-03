package org.booklore.service.metadata.parser;

import ch.qos.logback.classic.Level;
import org.booklore.service.metadata.LogCapture;
import org.booklore.model.dto.Book;
import org.booklore.model.dto.BookMetadata;
import org.booklore.model.dto.request.FetchMetadataRequest;
import org.booklore.model.dto.settings.AppSettings;
import org.booklore.model.dto.settings.MetadataProviderSettings;
import org.booklore.model.enums.MetadataProvider;
import org.booklore.service.appsettings.AppSettingService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.InputStream;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class LitresParserTest {

    @Mock
    private AppSettingService appSettingService;

    @Mock
    private HttpClient httpClient;

    private LitresParser parser;
    private String searchDuneJson;
    private String searchAuthorJson;
    private String detailDuneJson;
    private String detailAuthorJson;

    @BeforeEach
    void setUp() throws IOException {
        parser = new LitresParser(new ObjectMapper(), appSettingService, httpClient);
        searchDuneJson = readFixture("search-dune.json");
        searchAuthorJson = readFixture("search-author.json");
        detailDuneJson = readFixture("detail-dune.json");
        detailAuthorJson = readFixture("detail-author.json");
    }

    @Test
    void fetchMetadata_returnsEmptyWhenDisabled() {
        mockSettings(false);

        List<BookMetadata> results = parser.fetchMetadata(
                Book.builder().title("Дюна").build(),
                FetchMetadataRequest.builder().title("Дюна").build());

        assertThat(results).isEmpty();
        verifyNoInteractions(httpClient);
    }

    @Test
    void fetchMetadata_returnsEmptyForEmptyQuery() {
        mockSettings(true);

        List<BookMetadata> results = parser.fetchMetadata(
                Book.builder().title("Дюна").build(),
                FetchMetadataRequest.builder().build());

        assertThat(results).isEmpty();
        verifyNoInteractions(httpClient);
    }

    @Test
    void fetchMetadata_mapsFullLitresMetadataForTitleSearch() throws Exception {
        mockSettings(true);
        mockHttp(Map.of(
                "https://api.litres.ru/foundation/api/search", searchDuneJson,
                "https://api.litres.ru/foundation/api/arts/55339991", detailDuneJson));

        List<BookMetadata> results = parser.fetchMetadata(
                Book.builder().title("Дюна").build(),
                FetchMetadataRequest.builder().title("Дюна").author("Фрэнк Герберт").build());

        assertThat(results).hasSize(1);
        BookMetadata result = results.getFirst();

        assertThat(result.getProvider()).isEqualTo(MetadataProvider.Litres);
        assertThat(result.getLitresId()).isEqualTo("55339991");
        assertThat(result.getTitle()).isEqualTo("Дюна");
        assertThat(result.getSubtitle()).isNull();
        assertThat(result.getAuthors()).containsExactly("Фрэнк Герберт", "Юрий Соколов");
        assertThat(result.getDescription()).startsWith("Роман «Дюна», первая книга прославленной саги");
        assertThat(result.getThumbnailUrl()).isEqualTo("https://cdn.litres.ru/pub/c/cover/55339991.jpg");
        assertThat(result.getExternalUrl()).isEqualTo("https://www.litres.ru/book/frenk-gerbert/duna-55339991/");
        assertThat(result.getCategories()).contains("космическая фантастика", "зарубежная фантастика");
        assertThat(result.getTags()).contains("экранизации", "космоопера");
        assertThat(result.getSeriesName()).isEqualTo("Хроники Дюны");
        assertThat(result.getSeriesNumber()).isEqualTo(1.0f);
        assertThat(result.getSeriesTotal()).isEqualTo(6);
        assertThat(result.getPublishedDate()).isEqualTo(LocalDate.of(1965, 1, 1));
        assertThat(result.getIsbn13()).isEqualTo("9785171189334");
        assertThat(result.getIsbn10()).isNull();
        assertThat(result.getPageCount()).isEqualTo(694);
        assertThat(result.getLanguage()).isEqualTo("ru");
        assertThat(result.getPublisher()).isEqualTo("Издательство АСТ");
        assertThat(result.getLitresRating()).isEqualTo(4.6);
        assertThat(result.getLitresReviewCount()).isEqualTo(2406);
    }

    @Test
    void fetchMetadata_supportsAuthorOnlySearch() throws Exception {
        mockSettings(true);
        mockHttp(Map.of(
                "https://api.litres.ru/foundation/api/search", searchAuthorJson,
                "https://api.litres.ru/foundation/api/arts/72497368", detailAuthorJson));

        List<BookMetadata> results = parser.fetchMetadata(
                Book.builder().title("").build(),
                FetchMetadataRequest.builder().author("Сергей Лукьяненко").build());

        assertThat(results).hasSize(1);
        assertThat(results.getFirst().getTitle()).isEqualTo("Девятый");
        assertThat(results.getFirst().getAuthors()).containsExactly("Сергей Лукьяненко");
        assertThat(results.getFirst().getSeriesName()).isEqualTo("Небесное воинство");
        assertThat(results.getFirst().getSeriesNumber()).isEqualTo(2.0f);
    }

    @Test
    void fetchMetadata_searchesByIsbnAndValidatesIt() throws Exception {
        mockSettings(true);
        mockHttp(Map.of(
                "https://api.litres.ru/foundation/api/search", searchDuneJson,
                "https://api.litres.ru/foundation/api/arts/55339991", detailDuneJson));

        List<BookMetadata> results = parser.fetchMetadata(
                Book.builder().title("Дюна").build(),
                FetchMetadataRequest.builder().isbn("978-5-17-118933-4").build());

        assertThat(results).hasSize(1);
        assertThat(results.getFirst().getIsbn13()).isEqualTo("9785171189334");
    }

    @Test
    void fetchDetailedMetadata_mapsBookById() throws Exception {
        mockSettings(true);
        mockHttp(Map.of("https://api.litres.ru/foundation/api/arts/55339991", detailDuneJson));

        BookMetadata result = parser.fetchDetailedMetadata("55339991");

        assertThat(result).isNotNull();
        assertThat(result.getLitresId()).isEqualTo("55339991");
        assertThat(result.getTitle()).isEqualTo("Дюна");
    }

    @Test
    void fetchDetailedMetadata_rewritesAbsoluteCoverUrlsToWorkingCdnHost() throws Exception {
        // cdn2.litres.ru (and cdn1/3/4) reject TLS handshakes; cdn.litres.ru serves the same paths.
        mockSettings(true);
        mockHttp(Map.of("https://api.litres.ru/foundation/api/arts/55339991", detailDuneJson.replace(
                "\"/pub/c/cover/55339991.jpg\"", "\"https://cdn2.litres.ru/pub/c/cover/55339991.jpg\"")));

        BookMetadata result = parser.fetchDetailedMetadata("55339991");

        assertThat(result.getThumbnailUrl()).isEqualTo("https://cdn.litres.ru/pub/c/cover/55339991.jpg");
    }

    @Test
    void fetchDetailedMetadata_buildsCoverUrlFromIdWhenApiHasNoCover() throws Exception {
        mockSettings(true);
        mockHttp(Map.of("https://api.litres.ru/foundation/api/arts/55339991", detailDuneJson.replace(
                "\"cover_url\": \"/pub/c/cover/55339991.jpg\"", "\"cover_url\": null")));

        BookMetadata result = parser.fetchDetailedMetadata("55339991");

        assertThat(result.getThumbnailUrl()).isEqualTo("https://cdn.litres.ru/pub/c/cover/55339991.jpg");
    }

    @Test
    void fetchDetailedMetadata_retriesOnTooManyRequests() throws Exception {
        mockSettings(true);
        HttpResponse<String> tooManyRequests = response(429, "", Map.of("Retry-After", List.of("0")));
        HttpResponse<String> ok = response(200, detailDuneJson, Map.of());
        when(httpClient.<String>send(any(HttpRequest.class), any()))
                .thenReturn(tooManyRequests, ok);

        BookMetadata result = parser.fetchDetailedMetadata("55339991");

        assertThat(result).isNotNull();
        verify(httpClient, times(2)).send(any(HttpRequest.class), any());
    }

    @Test
    void fetchDetailedMetadata_doesNotRetryClientErrors() throws Exception {
        mockSettings(true);
        HttpResponse<String> badRequest = response(400, "", Map.of());
        when(httpClient.<String>send(any(HttpRequest.class), any()))
                .thenReturn(badRequest);

        BookMetadata result = parser.fetchDetailedMetadata("55339991");

        assertThat(result).isNull();
        verify(httpClient, times(1)).send(any(HttpRequest.class), any());
    }

    @Test
    void fetchDetailedMetadata_retriesApiErrorEnvelopeReturnedWithHttp200() throws Exception {
        mockSettings(true);
        HttpResponse<String> apiRateLimit = response(200,
                "{\"status\":429,\"error\":{\"title\":\"Too many requests\"}}",
                Map.of("Retry-After", List.of("0")));
        HttpResponse<String> ok = response(200, detailDuneJson, Map.of());
        when(httpClient.<String>send(any(HttpRequest.class), any()))
                .thenReturn(apiRateLimit, ok);

        BookMetadata result = parser.fetchDetailedMetadata("55339991");

        assertThat(result).isNotNull();
        verify(httpClient, times(2)).send(any(HttpRequest.class), any());
    }

    @Test
    void fetchMetadata_sendsExpectedRequestContract() throws Exception {
        mockSettings(true);
        List<HttpRequest> requests = new java.util.concurrent.CopyOnWriteArrayList<>();
        when(httpClient.<String>send(any(HttpRequest.class), any()))
                .thenAnswer(invocation -> {
                    HttpRequest request = invocation.getArgument(0);
                    requests.add(request);
                    String url = request.uri().toString();
                    return url.contains("/search")
                            ? response(200, searchDuneJson, Map.of())
                            : response(200, detailDuneJson, Map.of());
                });

        parser.fetchMetadata(Book.builder().title("Дюна").build(),
                FetchMetadataRequest.builder().title("Дюна").author("Фрэнк Герберт").build());

        assertThat(requests).isNotEmpty();
        HttpRequest searchRequest = requests.getFirst();
        assertThat(searchRequest.uri().getPath()).isEqualTo("/foundation/api/search");
        assertThat(searchRequest.uri().getRawQuery())
                .contains("q=%D0%94%D1%8E%D0%BD%D0%B0")
                .contains("types=text_book")
                .contains("limit=10");
        assertThat(searchRequest.headers().firstValue("User-Agent"))
                .hasValueSatisfying(value -> assertThat(value).contains("Mozilla/5.0"));
        assertThat(searchRequest.headers().firstValue("Accept-Language")).hasValue("ru-RU,ru;q=0.9");
        assertThat(searchRequest.headers().firstValue("Referer")).hasValue("https://www.litres.ru/");
    }

    @Test
    void fetchMetadata_doesNotReturnAuthorsOtherBooksWhenTitleIsPresent() throws Exception {
        mockSettings(true);
        List<HttpRequest> requests = new java.util.concurrent.CopyOnWriteArrayList<>();
        when(httpClient.<String>send(any(HttpRequest.class), any()))
                .thenAnswer(invocation -> {
                    HttpRequest request = invocation.getArgument(0);
                    requests.add(request);
                    String url = request.uri().toString();
                    if (url.contains("/search")) {
                        String query = request.uri().getQuery();
                        if (query != null && query.contains("Загадка")) {
                            return response(200, "{\"status\":200,\"payload\":{\"data\":[]}}", Map.of());
                        }
                        return response(200, searchDuneJson, Map.of());
                    }
                    return response(200, detailDuneJson.replace("Фрэнк Герберт", "Галина Герасимова"),
                            Map.of());
                });

        List<BookMetadata> results = parser.fetchMetadata(
                Book.builder().title("Загадка проклятого дома").build(),
                FetchMetadataRequest.builder()
                        .title("Загадка проклятого дома")
                        .author("Галина Герасимова")
                        .build());

        assertThat(results).isEmpty();
        assertThat(requests.stream()
                .map(request -> request.uri().getQuery())
                .filter(query -> query != null && query.startsWith("q=")))
                .allSatisfy(query -> assertThat(query).contains("Загадка"));
    }

    @Test
    void fetchMetadata_findsBookWhoseLibraryTitleHasSeriesPrefixAndMarker() throws Exception {
        mockSettings(true);
        mockHttp(Map.of(
                "https://api.litres.ru/foundation/api/search", searchDuneJson,
                "https://api.litres.ru/foundation/api/arts/55339991", detailDuneJson));

        List<BookMetadata> results = parser.fetchMetadata(
                Book.builder().build(),
                FetchMetadataRequest.builder().title("Хроники Дюны 1. Дюна (СИ)").author("Фрэнк Герберт").build());

        assertThat(results).extracting(BookMetadata::getLitresId).containsExactly("55339991");
    }

    @Test
    void fetchMetadata_searchesCleanedTitleAndSkipsDetailsOfOtherTitles() throws Exception {
        mockSettings(true);
        List<HttpRequest> requests = new java.util.concurrent.CopyOnWriteArrayList<>();
        when(httpClient.<String>send(any(HttpRequest.class), any()))
                .thenAnswer(invocation -> {
                    HttpRequest request = invocation.getArgument(0);
                    requests.add(request);
                    if (request.uri().getPath().endsWith("/search")) {
                        return response(200, searchDuneJson.replace("\"Дюна\"", "\"Мессия Дюны\""), Map.of());
                    }
                    return response(200, detailDuneJson, Map.of());
                });

        List<BookMetadata> results = parser.fetchMetadata(
                Book.builder().build(),
                FetchMetadataRequest.builder().title("Королева согласна (СИ)").author("Маргарита Ардо").build());

        assertThat(results).isEmpty();
        assertThat(requests).extracting(request -> request.uri().getPath())
                .allMatch(path -> path.endsWith("/search"));
        assertThat(requests).extracting(request -> request.uri().getQuery())
                .containsExactly("q=Королева согласна Маргарита Ардо&types=text_book&limit=10",
                        "q=Королева согласна&types=text_book&limit=10");
    }

    @Test
    void fetchMetadata_returnsEmptyWhenSearchResultsAreUnrelated() throws Exception {
        mockSettings(true);
        mockHttp(Map.of(
                "https://api.litres.ru/foundation/api/search", searchDuneJson,
                "https://api.litres.ru/foundation/api/arts/55339991", detailDuneJson));

        List<BookMetadata> results = parser.fetchMetadata(
                Book.builder().title("Совсем другая книга").build(),
                FetchMetadataRequest.builder().title("Совсем другая книга").build());

        assertThat(results).isEmpty();
    }

    @Test
    void fetchMetadata_retriesAuthorWithoutPatronymic() throws Exception {
        mockSettings(true);
        List<HttpRequest> requests = new java.util.concurrent.CopyOnWriteArrayList<>();
        when(httpClient.<String>send(any(HttpRequest.class), any()))
                .thenAnswer(invocation -> {
                    HttpRequest request = invocation.getArgument(0);
                    requests.add(request);
                    String url = request.uri().toString();
                    if (url.contains("/search")) {
                        String query = request.uri().getQuery();
                        if (query != null && query.contains("Васильевна")) {
                            return response(200, "{\"status\":200,\"payload\":{\"data\":[]}}", Map.of());
                        }
                        return response(200, searchDuneJson, Map.of());
                    }
                    return response(200, detailDuneJson.replace("Фрэнк Герберт", "Галина Герасимова"),
                            Map.of());
                });

        List<BookMetadata> results = parser.fetchMetadata(
                Book.builder().title("").build(),
                FetchMetadataRequest.builder().author("Галина Васильевна Герасимова").build());

        assertThat(results).isNotEmpty();
        assertThat(results.getFirst().getTitle()).isEqualTo("Дюна");
        assertThat(requests.stream()
                .map(request -> request.uri().getQuery())
                .filter(query -> query != null && query.contains("Герасимова")))
                .isNotEmpty();
    }

    @Test
    void fetchMetadata_returnsEmptyWhenSearchHasNoResults() throws Exception {
        mockSettings(true);
        mockHttp(Map.of("https://api.litres.ru/foundation/api/search",
                "{\"status\":200,\"payload\":{\"data\":[]}}"));

        List<BookMetadata> results = parser.fetchMetadata(
                Book.builder().title("Неизвестная книга").build(),
                FetchMetadataRequest.builder().title("Неизвестная книга").build());

        assertThat(results).isEmpty();
    }

    private void mockSettings(boolean enabled) {
        AppSettings appSettings = new AppSettings();
        MetadataProviderSettings providerSettings = new MetadataProviderSettings();
        MetadataProviderSettings.Litres litres = new MetadataProviderSettings.Litres();
        litres.setEnabled(enabled);
        providerSettings.setLitres(litres);
        appSettings.setMetadataProviderSettings(providerSettings);
        when(appSettingService.getAppSettings()).thenReturn(appSettings);
    }

    private void mockHttp(Map<String, String> bodiesByUrlPrefix) throws Exception {
        when(httpClient.<String>send(any(HttpRequest.class), any()))
                .thenAnswer(invocation -> {
                    HttpRequest request = invocation.getArgument(0);
                    String url = request.uri().toString();
                    return bodiesByUrlPrefix.entrySet().stream()
                            .filter(entry -> url.startsWith(entry.getKey()))
                            .findFirst()
                            .map(entry -> response(200, entry.getValue(), Map.of()))
                            .orElseGet(() -> response(404, "", Map.of()));
                });
    }

    @SuppressWarnings("unchecked")
    private HttpResponse<String> response(int status, String body, Map<String, List<String>> headers) {
        HttpResponse<String> httpResponse = mock(HttpResponse.class);
        when(httpResponse.statusCode()).thenReturn(status);
        when(httpResponse.body()).thenReturn(body);
        when(httpResponse.headers()).thenReturn(HttpHeaders.of(headers, (name, value) -> true));
        return httpResponse;
    }

    private String readFixture(String name) throws IOException {
        String path = "litres/" + name;
        try (InputStream stream = getClass().getClassLoader().getResourceAsStream(path)) {
            assertThat(stream).as("Fixture %s must exist", path).isNotNull();
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test
    void fetchTopMetadata_loadsStoredIdWithoutSearching() throws Exception {
        mockSettings(true);
        mockHttp(Map.of("https://api.litres.ru/foundation/api/arts/55339991", detailDuneJson));
        Book book = Book.builder().metadata(BookMetadata.builder().title("Дюна").litresId("55339991").build()).build();

        BookMetadata result = parser.fetchTopMetadata(book, FetchMetadataRequest.builder().title("Дюна").build());

        assertThat(result.getLitresId()).isEqualTo("55339991");
        verify(httpClient, times(1)).send(any(HttpRequest.class), any());
    }

    @Test
    void searchResponseWithoutDataListIsReported() throws Exception {
        mockSettings(true);
        mockHttp(Map.of("https://api.litres.ru/foundation/api/search", "{\"status\":200,\"payload\":{}}"));

        try (LogCapture logs = new LogCapture(LitresParser.class)) {
            parser.fetchMetadata(Book.builder().build(), FetchMetadataRequest.builder().title("Дюна").build());

            assertThat(logs.messages(Level.WARN)).anyMatch(message -> message.contains("API changed?"));
        }
    }
}
