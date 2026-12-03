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
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class Fb2TopParserTest {

    @Mock
    private AppSettingService appSettingService;

    @Mock
    private HttpClient httpClient;

    private Fb2TopParser parser;
    private String searchMasterHtml;
    private String detailMasterHtml;
    private String detailNoposterHtml;

    @BeforeEach
    void setUp() throws IOException {
        parser = new Fb2TopParser(appSettingService, httpClient, 0L);
        searchMasterHtml = readFixture("search-master.html");
        detailMasterHtml = readFixture("detail-master.html");
        detailNoposterHtml = readFixture("detail-noposter.html");
    }

    @Test
    void fetchMetadata_returnsEmptyWhenDisabled() {
        mockSettings(false);

        List<BookMetadata> results = parser.fetchMetadata(
                Book.builder().title("Мастер и Маргарита").build(),
                FetchMetadataRequest.builder().title("Мастер и Маргарита").build());

        assertThat(results).isEmpty();
        verifyNoInteractions(httpClient);
    }

    @Test
    void fetchMetadata_returnsEmptyForEmptyQuery() {
        mockSettings(true);

        List<BookMetadata> results = parser.fetchMetadata(
                Book.builder().title("Мастер и Маргарита").build(),
                FetchMetadataRequest.builder().build());

        assertThat(results).isEmpty();
        verifyNoInteractions(httpClient);
    }

    @Test
    void fetchMetadata_returnsEmptyForIsbnOnlyWithoutHttp() {
        mockSettings(true);

        List<BookMetadata> results = parser.fetchMetadata(
                Book.builder().title("Мастер и Маргарита").build(),
                FetchMetadataRequest.builder().isbn("978-5-00112-063-6").build());

        assertThat(results).isEmpty();
        verifyNoInteractions(httpClient);
    }

    @Test
    void fetchMetadata_retriesWithTitleAfterSeriesPrefix() throws Exception {
        mockSettings(true);
        mockHttp(Map.of(
                searchUrl("Память пепла"), searchPage(
                        card("pamyat-pepla-101", "Память пепла", "Тереза Тур"),
                        card("tom-3-pamyat-pepla-102", "Том 3. Память пепла", "Тереза Тур"),
                        card("pamyat-pepla-103", "Память пепла", "Иван Петров"))));

        List<BookMetadata> results = parser.fetchMetadata(
                Book.builder().build(),
                FetchMetadataRequest.builder().title("Империя Тигвердов. Память пепла").author("Тереза Тур").build());

        assertThat(results).extracting(BookMetadata::getFb2TopId).containsExactly("pamyat-pepla-101");
    }

    @Test
    void fetchMetadata_ignoresSelfPublishedMarkerAndSeriesPosition() throws Exception {
        mockSettings(true);
        mockHttp(Map.of(
                searchUrl("Невеста идет в наследство"), searchPage(
                        card("nevesta-idet-v-nasledstvo-201", "2,5. Невеста идет в наследство", "Надежда Мамаева"))));

        List<BookMetadata> results = parser.fetchMetadata(
                Book.builder().build(),
                FetchMetadataRequest.builder()
                        .title("Невеста идет в наследство (СИ)")
                        .author("Надежда Николаевна Мамаева")
                        .build());

        assertThat(results).extracting(BookMetadata::getFb2TopId).containsExactly("nevesta-idet-v-nasledstvo-201");
    }

    @Test
    void fetchMetadata_dropsCardWhoseDetailPageIsAnotherEdition() throws Exception {
        mockSettings(true);
        String omnibus = detailMasterHtml.replace("Мастер и Маргарита", "Единственный дракон. Книги 1 и 2")
                .replace("Михаил Афанасьевич Булгаков", "Наталья Александровна Сапункова");
        mockHttp(Map.of(
                searchUrl("Нечаянные крылья"), searchPage(
                        card("nechayannye-krylyya-576744", "Нечаянные крылья", "Наталья Сапункова")),
                "https://fb2.top/nechayannye-krylyya-576744", omnibus));

        List<BookMetadata> results = parser.fetchMetadata(
                Book.builder().build(),
                FetchMetadataRequest.builder()
                        .title("Единственный дракон. Нечаянные крылья")
                        .author("Наталья Александровна Сапункова")
                        .build());

        assertThat(results).isEmpty();
    }

    @Test
    void fetchMetadata_repeatsSearchAfterRateLimitPage() throws Exception {
        mockSettings(true);
        Fb2TopParser limitedParser = new Fb2TopParser(appSettingService, httpClient, 0L, new long[]{0L, 0L});
        String limited = readFixture("search-rate-limited.html");
        HttpResponse<String> limitPage = response(200, limited, Map.of());
        HttpResponse<String> results = response(200, searchPage(card("pamyat-pepla-101", "Память пепла", "Тереза Тур")), Map.of());
        HttpResponse<String> detail = response(200, detailMasterHtml.replace("Мастер и Маргарита", "Память пепла")
                .replace("Михаил Афанасьевич Булгаков", "Тереза Тур"), Map.of());
        when(httpClient.<String>send(any(HttpRequest.class), any())).thenReturn(limitPage, results, detail);

        List<BookMetadata> found = limitedParser.fetchMetadata(Book.builder().build(),
                FetchMetadataRequest.builder().title("Память пепла").author("Тереза Тур").build());

        assertThat(found).extracting(BookMetadata::getFb2TopId).containsExactly("pamyat-pepla-101");
    }

    @Test
    void fetchMetadata_stopsWhenRateLimitPersists() throws Exception {
        mockSettings(true);
        Fb2TopParser limitedParser = new Fb2TopParser(appSettingService, httpClient, 0L, new long[]{0L, 0L});
        mockHttp(Map.of("https://fb2.top/search", readFixture("search-rate-limited.html")));

        List<BookMetadata> found = limitedParser.fetchMetadata(Book.builder().build(),
                FetchMetadataRequest.builder().title("Империя Тигвердов. Память пепла").author("Тереза Тур").build());

        assertThat(found).isEmpty();
        // The first query and its two repeats, then no further title or author variants.
        verify(httpClient, times(3)).send(any(HttpRequest.class), any());
    }

    private static String searchUrl(String query) {
        return "https://fb2.top/search?text="
                + java.net.URLEncoder.encode(query, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private static String searchPage(String... cards) {
        return "<!doctype html><html><body><div class=\"row\">" + String.join("", cards) + "</div></body></html>";
    }

    private static String card(String id, String title, String author) {
        return """
                <div class="p-1 col"><div class="book-card">
                  <div class="poster-box"><a href="/%1$s"><img class="img-fluid lazyload" data-src="/img/noposter.jpg"></a></div>
                  <div class="body-box">
                    <div class="card-title"><a href="/%1$s">%2$s</a></div>
                    <div class="authors-box">%3$s</div>
                  </div>
                </div></div>
                """.formatted(id, title, author);
    }

    @Test
    void fetchMetadata_parsesCardsFiltersNoiseAndHydratesTopResults() throws Exception {
        mockSettings(true);
        mockHttp(Map.of(
                "https://fb2.top/search", searchMasterHtml,
                "https://fb2.top/master-i-margarita-66372", detailMasterHtml));

        List<BookMetadata> results = parser.fetchMetadata(
                Book.builder().title("Мастер и Маргарита").build(),
                FetchMetadataRequest.builder()
                        .title("Мастер и Маргарита")
                        .author("Михаил Булгаков")
                        .build());

        assertThat(results).hasSize(3);
        assertThat(results).extracting(BookMetadata::getTitle)
                .containsOnly("Мастер и Маргарита");
        assertThat(results).extracting(BookMetadata::getFb2TopId)
                .doesNotContain("analiz-romana-m-bulgakova-quot-master-i-margarita-quot-279514",
                        "tom-9-master-i-margarita-745446",
                        "master-i-margarita-okonchanie-520303",
                        "master-i-margarita-999999");

        BookMetadata first = results.getFirst();
        assertThat(first.getProvider()).isEqualTo(MetadataProvider.FB2_TOP);
        assertThat(first.getFb2TopId()).isEqualTo("master-i-margarita-66372");
        assertThat(first.getTitle()).isEqualTo("Мастер и Маргарита");
        assertThat(first.getAuthors()).containsExactly("Михаил Афанасьевич Булгаков");
        assertThat(first.getPublishedDate()).isEqualTo(LocalDate.of(2006, 1, 1));
        assertThat(first.getPageCount()).isEqualTo(386);
        assertThat(first.getFb2TopRating()).isEqualTo(3.66216);
        assertThat(first.getFb2TopReviewCount()).isEqualTo(37);
        assertThat(first.getDescription()).contains("Роман о добре и зле");
        assertThat(first.getCategories()).contains("Советская классическая проза");
        assertThat(first.getSeriesName()).isEqualTo("Эксмо-Классика");
        assertThat(first.getThumbnailUrl()).isEqualTo(
                "https://sun9-39.userapi.com/impg/UybK8JGw6-Cvb1WMHVxgVNOFJflt2AwfyHWbnQ/ycoSEwPrLNY.jpg?size=320x419&quality=96&type=album");
        assertThat(first.getExternalUrl()).isEqualTo("https://fb2.top/master-i-margarita-66372");
        assertThat(first.getIsbn13()).isNull();
        assertThat(first.getIsbn10()).isNull();

        BookMetadata fallbackToCard = results.get(1);
        assertThat(fallbackToCard.getFb2TopId()).isEqualTo("master-i-margarita-588297");
        assertThat(fallbackToCard.getAuthors()).containsExactly("Михаил Булгаков");
        assertThat(fallbackToCard.getFb2TopRating()).isEqualTo(4.15);
        assertThat(fallbackToCard.getThumbnailUrl()).startsWith("https://sun9-32.userapi.com/");

        BookMetadata placeholderCover = results.get(2);
        assertThat(placeholderCover.getFb2TopId()).isEqualTo("master-i-margarita-262795");
        assertThat(placeholderCover.getThumbnailUrl()).isNull();
    }

    @Test
    void fetchMetadata_solvesJavaScriptChallengeAndRetriesWithCookies() throws Exception {
        mockSettings(true);
        String challenge = """
                <!doctype html><html lang="ru"><head>
                  <title>Открываем главу…</title>
                  <script>
                    document.cookie='rg_h=challengeToken; path=/; max-age=604800; SameSite=Lax';
                    document.cookie='rg_e=1795916062; path=/; max-age=604800; SameSite=Lax';
                  </script>
                </head><body><p>Открываем главу…</p></body></html>
                """;
        List<HttpRequest> requests = new CopyOnWriteArrayList<>();
        when(httpClient.<String>send(any(HttpRequest.class), any()))
                .thenAnswer(invocation -> {
                    HttpRequest request = invocation.getArgument(0);
                    requests.add(request);
                    if (request.uri().getPath().equals("/search")) {
                        if (requests.size() == 1) {
                            return response(503, challenge, Map.of("Retry-After", List.of("5")));
                        }
                        return response(200, searchMasterHtml, Map.of());
                    }
                    return response(200, detailMasterHtml, Map.of());
                });

        List<BookMetadata> results = parser.fetchMetadata(
                Book.builder().title("Мастер и Маргарита").build(),
                FetchMetadataRequest.builder().title("Мастер и Маргарита").build());

        assertThat(results).isNotEmpty();
        assertThat(requests.getFirst().headers().firstValue("Cookie"))
                .as("the first request must be cookie-less to receive the challenge")
                .isEmpty();
        assertThat(requests.stream()
                .filter(request -> request.uri().getPath().equals("/search"))
                .count())
                .isEqualTo(2);
        HttpRequest retried = requests.get(1);
        assertThat(retried.headers().firstValue("Cookie"))
                .hasValueSatisfying(cookie -> assertThat(cookie)
                        .contains("rg_h=challengeToken", "rg_e=1795916062"));
    }

    @Test
    void fetchMetadata_rejectsChallengeCookieWithControlCharacters() throws Exception {
        mockSettings(true);
        String challenge = """
                <html><body><script>
                  document.cookie='rg_h=bad\u0001value; path=/; max-age=604800';
                </script></body></html>
                """;
        List<HttpRequest> requests = new CopyOnWriteArrayList<>();
        when(httpClient.<String>send(any(HttpRequest.class), any()))
                .thenAnswer(invocation -> {
                    HttpRequest request = invocation.getArgument(0);
                    requests.add(request);
                    if (request.uri().getPath().equals("/search")) {
                        if (requests.size() == 1) {
                            return response(503, challenge, Map.of("Retry-After", List.of("0")));
                        }
                        return response(200, searchMasterHtml, Map.of());
                    }
                    return response(200, detailMasterHtml, Map.of());
                });

        List<BookMetadata> results = parser.fetchMetadata(
                Book.builder().title("Мастер и Маргарита").build(),
                FetchMetadataRequest.builder().title("Мастер и Маргарита").build());

        assertThat(results).isNotEmpty();
        assertThat(requests.get(1).headers().firstValue("Cookie"))
                .as("unsafe cookie values must never become request headers")
                .isEmpty();
    }

    @Test
    void fetchMetadata_usesTextQueryParameter() throws Exception {
        mockSettings(true);
        List<HttpRequest> requests = new CopyOnWriteArrayList<>();
        when(httpClient.<String>send(any(HttpRequest.class), any()))
                .thenAnswer(invocation -> {
                    HttpRequest request = invocation.getArgument(0);
                    requests.add(request);
                    if (request.uri().getPath().equals("/search")) {
                        return response(200, searchMasterHtml, Map.of());
                    }
                    return response(404, "", Map.of());
                });

        parser.fetchMetadata(
                Book.builder().title("Мастер и Маргарита").build(),
                FetchMetadataRequest.builder().title("Мастер и Маргарита").build());

        HttpRequest searchRequest = requests.stream()
                .filter(request -> request.uri().getPath().equals("/search"))
                .findFirst()
                .orElseThrow();
        String query = searchRequest.uri().getRawQuery();
        assertThat(query).startsWith("text=");
        assertThat(query).doesNotContain("q=");
        assertThat(query).contains("%D0%9C%D0%B0%D1%81%D1%82%D0%B5%D1%80");
    }

    @Test
    void fetchMetadata_supportsAuthorOnlySearch() throws Exception {
        mockSettings(true);
        mockHttp(Map.of(
                "https://fb2.top/search", searchMasterHtml,
                "https://fb2.top/master-i-margarita-66372", detailMasterHtml));

        List<BookMetadata> results = parser.fetchMetadata(
                Book.builder().title("").build(),
                FetchMetadataRequest.builder().author("Булгаков").build());

        assertThat(results).isNotEmpty();
        assertThat(results).allSatisfy(metadata -> assertThat(metadata.getAuthors())
                .anyMatch(author -> author.contains("Булгаков")));
    }

    @Test
    void fetchDetailedMetadata_parsesMicrodata() throws Exception {
        mockSettings(true);
        mockHttp(Map.of("https://fb2.top/master-i-margarita-66372", detailMasterHtml));

        BookMetadata result = parser.fetchDetailedMetadata("master-i-margarita-66372");

        assertThat(result).isNotNull();
        assertThat(result.getProvider()).isEqualTo(MetadataProvider.FB2_TOP);
        assertThat(result.getFb2TopId()).isEqualTo("master-i-margarita-66372");
        assertThat(result.getTitle()).isEqualTo("Мастер и Маргарита");
        assertThat(result.getAuthors()).containsExactly("Михаил Афанасьевич Булгаков");
        assertThat(result.getPublishedDate()).isEqualTo(LocalDate.of(2006, 1, 1));
        assertThat(result.getPageCount()).isEqualTo(386);
        assertThat(result.getFb2TopRating()).isEqualTo(3.66216);
        assertThat(result.getFb2TopReviewCount()).isEqualTo(37);
        assertThat(result.getCategories()).containsExactly(
                "Советская классическая проза", "Русская классическая проза");
        assertThat(result.getSeriesName()).isEqualTo("Эксмо-Классика");
        assertThat(result.getDescription()).contains("Роман о добре и зле",
                "Одно из главных произведений");
        assertThat(result.getExternalUrl()).isEqualTo("https://fb2.top/master-i-margarita-66372");
        assertThat(result.getLanguage()).isEqualTo("ru");
        assertThat(result.getThumbnailUrl()).contains("sun9-39.userapi.com");
        assertThat(result.getIsbn13()).isNull();
        assertThat(result.getIsbn10()).isNull();
    }

    @Test
    void fetchDetailedMetadata_readsCoverFromImageAttributeWithoutOpenGraph() throws Exception {
        mockSettings(true);
        String html = """
                <!doctype html><html lang="ru"><head>
                  <link rel="canonical" href="https://fb2.top/master-i-margarita-66372"/>
                </head><body>
                  <img src="https://sun9-1.userapi.com/cover.jpg" class="book-info-poster-img" itemprop="image">
                  <h1 itemprop="name">Мастер и Маргарита</h1>
                </body></html>
                """;
        mockHttp(Map.of("https://fb2.top/master-i-margarita-66372", html));

        BookMetadata result = parser.fetchDetailedMetadata("master-i-margarita-66372");

        assertThat(result).isNotNull();
        assertThat(result.getThumbnailUrl()).isEqualTo("https://sun9-1.userapi.com/cover.jpg");
    }

    @Test
    void fetchDetailedMetadata_ignoresPlaceholderCover() throws Exception {
        mockSettings(true);
        mockHttp(Map.of("https://fb2.top/master-i-margarita-66372", detailNoposterHtml));

        BookMetadata result = parser.fetchDetailedMetadata("master-i-margarita-66372");

        assertThat(result).isNotNull();
        assertThat(result.getTitle()).isEqualTo("Мастер и Маргарита");
        assertThat(result.getThumbnailUrl()).isNull();
    }

    @Test
    void fetchDetailedMetadata_retriesOnTooManyRequests() throws Exception {
        mockSettings(true);
        HttpResponse<String> tooManyRequests = response(429, "", Map.of("Retry-After", List.of("0")));
        HttpResponse<String> ok = response(200, detailMasterHtml, Map.of());
        when(httpClient.<String>send(any(HttpRequest.class), any()))
                .thenReturn(tooManyRequests, ok);

        BookMetadata result = parser.fetchDetailedMetadata("master-i-margarita-66372");

        assertThat(result).isNotNull();
        verify(httpClient, times(2)).send(any(HttpRequest.class), any());
    }

    @Test
    void fetchDetailedMetadata_returnsNullForNonRetryableStatus() throws Exception {
        mockSettings(true);
        HttpResponse<String> badRequest = response(400, "", Map.of());
        when(httpClient.<String>send(any(HttpRequest.class), any()))
                .thenReturn(badRequest);

        BookMetadata result = parser.fetchDetailedMetadata("master-i-margarita-66372");

        assertThat(result).isNull();
        verify(httpClient, times(1)).send(any(HttpRequest.class), any());
    }

    @Test
    void fetchDetailedMetadata_rejectsInvalidIdWithoutHttp() {
        mockSettings(true);

        assertThat(parser.fetchDetailedMetadata("../etc/passwd")).isNull();
        verifyNoInteractions(httpClient);
    }

    @Test
    void metadataProviderSerializesAsFrontendId() {
        assertThat(new tools.jackson.databind.ObjectMapper()
                .writeValueAsString(MetadataProvider.FB2_TOP))
                .isEqualTo("\"Fb2Top\"");
    }

    private void mockSettings(boolean enabled) {
        AppSettings appSettings = new AppSettings();
        MetadataProviderSettings providerSettings = new MetadataProviderSettings();
        MetadataProviderSettings.Fb2Top fb2Top = new MetadataProviderSettings.Fb2Top();
        fb2Top.setEnabled(enabled);
        providerSettings.setFb2Top(fb2Top);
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
        String path = "fb2top/" + name;
        try (InputStream stream = getClass().getClassLoader().getResourceAsStream(path)) {
            assertThat(stream).as("Fixture %s must exist", path).isNotNull();
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private List<String> requestedUrls() throws Exception {
        return mockingDetails(httpClient).getInvocations().stream()
                .filter(invocation -> invocation.getMethod().getName().equals("send"))
                .map(invocation -> ((HttpRequest) invocation.getArgument(0)).uri().toString())
                .toList();
    }

    @Test
    void fetchTopMetadata_loadsStoredIdWithoutSearching() throws Exception {
        mockSettings(true);
        mockHttp(Map.of("https://fb2.top/master-i-margarita-66372", detailMasterHtml));
        Book book = Book.builder().metadata(BookMetadata.builder()
                .title("Мастер и Маргарита").fb2TopId("master-i-margarita-66372").build()).build();

        BookMetadata result = parser.fetchTopMetadata(book,
                FetchMetadataRequest.builder().title("Мастер и Маргарита").author("Михаил Булгаков").build());

        assertThat(result.getFb2TopId()).isEqualTo("master-i-margarita-66372");
        assertThat(requestedUrls()).noneMatch(url -> url.contains("/search"));
    }

    @Test
    void fetchTopMetadata_searchesWhenStoredIdIsGone() throws Exception {
        mockSettings(true);
        mockHttp(Map.of(
                "https://fb2.top/search", searchMasterHtml,
                "https://fb2.top/master-i-margarita-66372", detailMasterHtml));
        Book book = Book.builder().metadata(BookMetadata.builder()
                .title("Мастер и Маргарита").fb2TopId("udalennaya-kniga-1").build()).build();

        BookMetadata result = parser.fetchTopMetadata(book,
                FetchMetadataRequest.builder().title("Мастер и Маргарита").author("Михаил Булгаков").build());

        assertThat(result).isNotNull();
        assertThat(requestedUrls()).anyMatch(url -> url.contains("/search"));
    }

    @Test
    void fetchTopMetadata_stopsLoadingDetailsAtAnExactMatch() throws Exception {
        mockSettings(true);
        // Every card opens the same detail page: the first one is already an exact match.
        when(httpClient.<String>send(any(HttpRequest.class), any())).thenAnswer(invocation -> {
            String url = ((HttpRequest) invocation.getArgument(0)).uri().toString();
            return response(200, url.contains("/search") ? searchMasterHtml : detailMasterHtml, Map.of());
        });
        FetchMetadataRequest request = FetchMetadataRequest.builder()
                .title("Мастер и Маргарита").author("Михаил Булгаков").build();

        BookMetadata top = parser.fetchTopMetadata(Book.builder().build(), request);
        long detailsForTop = requestedUrls().stream().filter(url -> !url.contains("/search")).count();
        List<BookMetadata> all = parser.fetchMetadata(Book.builder().build(), request);
        long detailsForAll = requestedUrls().stream().filter(url -> !url.contains("/search")).count() - detailsForTop;

        assertThat(detailsForTop).isEqualTo(1);
        assertThat(detailsForAll).isGreaterThan(1);
        assertThat(top.getTitle()).isEqualTo(all.getFirst().getTitle());
    }

    @Test
    void searchPageWithoutCardsOrNothingFoundMessageIsReported() throws Exception {
        mockSettings(true);
        mockHttp(Map.of("https://fb2.top/search", "<html><body><div class=\"new-layout\"></div></body></html>"));

        try (LogCapture logs = new LogCapture(Fb2TopParser.class)) {
            parser.fetchMetadata(Book.builder().build(), FetchMetadataRequest.builder().title("Дюна").build());

            assertThat(logs.messages(Level.WARN)).anyMatch(message -> message.contains("layout changed?"));
        }
    }

    @Test
    void searchWithoutResultsIsNotReported() throws Exception {
        mockSettings(true);
        mockHttp(Map.of("https://fb2.top/search",
                "<html><body><p>По запросу «щыжюхзвкь» ничего не найдено. Проверьте написание.</p></body></html>"));

        try (LogCapture logs = new LogCapture(Fb2TopParser.class)) {
            parser.fetchMetadata(Book.builder().build(), FetchMetadataRequest.builder().title("щыжюхзвкь").build());

            assertThat(logs.messages(Level.WARN)).noneMatch(message -> message.contains("layout changed?"));
            assertThat(logs.messages(Level.INFO)).contains("FB2.top: nothing found for \"щыжюхзвкь\"");
        }
    }
}
