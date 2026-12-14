
package org.booklore.service.metadata.parser;

import ch.qos.logback.classic.Level;
import org.booklore.model.dto.Book;
import org.booklore.model.dto.BookMetadata;
import org.booklore.model.dto.request.FetchMetadataRequest;
import org.booklore.model.dto.settings.AppSettings;
import org.booklore.model.dto.settings.MetadataProviderSettings;
import org.booklore.model.dto.settings.MetadataPublicReviewsSettings;
import org.booklore.model.enums.MetadataProvider;
import org.booklore.service.appsettings.AppSettingService;
import org.booklore.service.metadata.LogCapture;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Paths;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
public class GoodReadsParserTest {
    @Mock
    private AppSettingService appSettingService;

    @Mock
    private HttpClient httpClient;

    private GoodReadsParser parser;

    private String exampleSearchJsonFixture;

    private String exampleGraphqlResponseFixture;

    @BeforeEach
    void setUp() throws IOException {
        parser = new GoodReadsParser(
                httpClient,
                appSettingService,
                new ObjectMapper()
        );

        exampleSearchJsonFixture = readFixture("example-search.json");
        exampleGraphqlResponseFixture = readFixture("example-graphql-response.json");
    }

    private void mockSettings(boolean enabled) {
        AppSettings appSettings = new AppSettings();
        MetadataProviderSettings providerSettings = new MetadataProviderSettings();
        MetadataProviderSettings.Goodreads goodreads = new MetadataProviderSettings.Goodreads();
        goodreads.setEnabled(enabled);
        providerSettings.setGoodReads(goodreads);
        appSettings.setMetadataProviderSettings(providerSettings);

        MetadataPublicReviewsSettings.ReviewProviderConfig provider = MetadataPublicReviewsSettings.ReviewProviderConfig.builder()
                .provider(MetadataProvider.GoodReads)
                .enabled(enabled)
                .build();

        MetadataPublicReviewsSettings reviewSettings = MetadataPublicReviewsSettings.builder()
                .providers(Set.of(provider))
                        .build();

        appSettings.setMetadataPublicReviewsSettings(reviewSettings);

        when(appSettingService.getAppSettings()).thenReturn(appSettings);
    }

    private String readFixture(String fixtureName) throws IOException {
        String filename = Paths.get("goodreads", fixtureName + ".fixture").toString();

        try (InputStream is = getClass().getClassLoader().getResourceAsStream(filename)) {
            assert is != null;

            return new String(is.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @SuppressWarnings("unchecked")
    private HttpResponse<String> getMockResponse(int statusCode, String response) {
        HttpResponse<String> httpResponse = (HttpResponse<String>) mock(HttpResponse.class);

        when(httpResponse.statusCode()).thenReturn(statusCode);

        if (response != null) {
            when(httpResponse.body()).thenReturn(response);
        }

        return httpResponse;
    }

    @SuppressWarnings("unchecked")
    private void mockHttpClientResponse(String urlPrefix, int statusCode, String response) throws Exception {
        when(
                httpClient.<String>send(
                        argThat(r -> r != null && r.uri() != null && r.uri().toString().startsWith(urlPrefix)),
                        any()
                )
        ).thenAnswer((_) -> getMockResponse(statusCode, response));
    }

    @Test
    void testFetchMetadata_EmptyQuery() {
        // Given
        Book book = Book.builder()
                .title("Test Book")
                .build();

        FetchMetadataRequest request = FetchMetadataRequest.builder()
                .build();
        // Empty query - no title or ISBN

        // When
        List<BookMetadata> results = parser.fetchMetadata(book, request);

        // Then
        assertThat(results).isNotNull();
        assertThat(results).as("Should return empty list when query is empty").isEmpty();
    }

    @Test
    void testFetchMetadata_parsesBook() throws Exception {
        // Given
        Book book = Book.builder()
                .title("A Clockwork Orange")
                .build();

        FetchMetadataRequest request = FetchMetadataRequest.builder()
                .title("A Clockwork Orange")
                .author("Anthony Burgess")
                .build();

        // Mock enabled provider
        mockSettings(true);

        // Two expected URLs: search + GraphQL
        mockHttpClientResponse("https://www.goodreads.com/book/auto_complete", 200, exampleSearchJsonFixture);
        mockBooks(exampleBook());

        // When
        List<BookMetadata> results = parser.fetchMetadata(book, request);

        // Then
        assertThat(results).isNotNull();
        assertThat(results).as("Should return results for real book").isNotEmpty();

        BookMetadata result = results.getFirst();
        assertThat(result.getTitle()).isEqualTo("A Clockwork Orange");
        assertThat(result.getIsbn10()).isEqualTo("0393341763");
        assertThat(result.getIsbn13()).isEqualTo("9780393341768");
        assertThat(result.getGoodreadsId()).isEqualTo("41817486");
        assertThat(result.getAuthors()).isNotNull();
        assertThat(result.getAuthors()).hasSize(1);
        assertThat(result.getAuthors().getFirst()).isEqualTo("Anthony Burgess");

        // The description is very long, but we need to make sure we're in the right ballpark.
        assertThat(result.getDescription()).startsWith("In Anthony Burgess's influential");
        assertThat(result.getDescription()).hasSize(511);
    }

    @Test
    void testFetchMetadata_addsExternalUrl() throws Exception {
        // Given
        Book book = Book.builder()
                .title("A Clockwork Orange")
                .build();

        FetchMetadataRequest request = FetchMetadataRequest.builder()
                .title("A Clockwork Orange")
                .author("Anthony Burgess")
                .build();

        // Mock enabled provider
        mockSettings(true);

        // Two expected URLs: search + GraphQL
        mockHttpClientResponse("https://www.goodreads.com/book/auto_complete", 200, exampleSearchJsonFixture);
        mockBooks(exampleBook());

        // When
        List<BookMetadata> results = parser.fetchMetadata(book, request);

        // Then
        assertThat(results).isNotNull();
        assertThat(results).as("Should return results for real book").isNotEmpty();

        BookMetadata result = results.getFirst();
        assertThat(result.getExternalUrl()).isEqualTo("https://www.goodreads.com/book/show/41817486");
    }

    @Test
    void testFetchMetadata_withRateLimitingError() throws Exception {
        // Given
        Book book = Book.builder()
                .title("A Clockwork Orange")
                .build();

        FetchMetadataRequest request = FetchMetadataRequest.builder()
                .title("A Clockwork Orange")
                .author("Anthony Burgess")
                .build();

        // Two expected URLs
        mockHttpClientResponse("https://www.goodreads.com/book/auto_complete", 429, null);

        // When
        List<BookMetadata> results = parser.fetchMetadata(book, request);

        // Then
        assertThat(results).isNotNull();
        assertThat(results).as("Should not return results").isEmpty();
    }

    private static final String GRAPHQL_URL = "https://kxbwmqov6jgg3daaamb744ycu4.appsync-api.us-east-1.amazonaws.com/graphql";
    private static final String ISBN_URL = "https://www.goodreads.com/book/isbn/";
    private static final String SEARCH_URL = "https://www.goodreads.com/book/auto_complete";
    private static final ObjectMapper JSON = new ObjectMapper();

    /** The book of the GraphQL fixture: "A Clockwork Orange" by Anthony Burgess, ISBN 9780393341768. */
    private JsonNode exampleBook() {
        return JSON.readTree(exampleGraphqlResponseFixture).path("data").path("getBookByLegacyId");
    }

    private JsonNode book(String title, String author, String isbn13) {
        ObjectNode book = JSON.createObjectNode().put("title", title);
        book.putObject("primaryContributorEdge").putObject("node").put("name", author);
        book.putObject("details").put("isbn13", isbn13);
        return book;
    }

    /** Answers one GraphQL request for several books, the way Goodreads does: one alias per book. */
    private void mockBooks(JsonNode... books) throws Exception {
        ObjectNode root = JSON.createObjectNode();
        ObjectNode data = root.putObject("data");
        for (int i = 0; i < books.length; i++) {
            data.set("book" + i, books[i]);
            if (books[i] == null) {
                root.withArray("errors").addObject().put("errorType", "RESOURCE_NOT_FOUND")
                        .putArray("path").add("book" + i);
            }
        }
        mockHttpClientResponse(GRAPHQL_URL, 200, root.toString());
    }

    private String searchEntry(String id, String title, String author) {
        return "{\"bookId\":\"%s\",\"workId\":\"w%s\",\"title\":\"%s\",\"author\":{\"name\":\"%s\"},\"ratingsCount\":5}"
                .formatted(id, id, title, author);
    }

    @SuppressWarnings("unchecked")
    private void mockIsbnLookup(String landingUrl) throws Exception {
        HttpResponse<Void> response = (HttpResponse<Void>) mock(HttpResponse.class);
        when(response.uri()).thenReturn(URI.create(landingUrl));
        when(httpClient.<Void>send(argThat(r -> r != null && r.uri().toString().startsWith(ISBN_URL)), any()))
                .thenReturn(response);
    }

    private List<HttpRequest> requestsTo(String urlPrefix) {
        return mockingDetails(httpClient).getInvocations().stream()
                .filter(invocation -> invocation.getMethod().getName().equals("send"))
                .map(invocation -> (HttpRequest) invocation.getArgument(0))
                .filter(request -> request.uri().toString().startsWith(urlPrefix))
                .toList();
    }

    private FetchMetadataRequest darkWorldRequest() {
        return FetchMetadataRequest.builder()
                .isbn("9785992215137").title("Интриги темного мира").author("Вера Чиркова").build();
    }

    @Test
    void isbnRedirectWithoutSlugKeepsTheWholeId() throws Exception {
        mockSettings(true);
        // Seen live: the last digit was taken for the slug, 20341995 became 2034199,
        // and that ID is "My Grandfather's House" by Bruce Coville.
        mockIsbnLookup("https://www.goodreads.com/book/show/20341995");
        mockHttpClientResponse(SEARCH_URL, 200, "[]");
        mockBooks(book("Интриги темного мира", "Вера Чиркова", "9785992215137"));

        List<BookMetadata> results = parser.fetchMetadata(Book.builder().build(), darkWorldRequest());

        assertThat(results).extracting(BookMetadata::getGoodreadsId).containsExactly("20341995");
    }

    @Test
    void isbnRedirectWithSlugKeepsOnlyTheId() throws Exception {
        mockSettings(true);
        mockIsbnLookup("https://www.goodreads.com/book/show/20341995-intrigi");
        mockHttpClientResponse(SEARCH_URL, 200, "[]");
        mockBooks(book("Интриги темного мира", "Вера Чиркова", "9785992215137"));

        List<BookMetadata> results = parser.fetchMetadata(Book.builder().build(), darkWorldRequest());

        assertThat(results).extracting(BookMetadata::getGoodreadsId).containsExactly("20341995");
    }

    @Test
    void isbnResultOfAnotherBookIsDropped() throws Exception {
        mockSettings(true);
        mockIsbnLookup("https://www.goodreads.com/book/show/2034199");
        mockHttpClientResponse(SEARCH_URL, 200, "[]");
        mockBooks(book("My Grandfather's House", "Bruce Coville", "9780816738045"));

        assertThat(parser.fetchMetadata(Book.builder().build(), darkWorldRequest())).isEmpty();
    }

    @Test
    void unknownIsbnDoesNotQueryBookDetails() throws Exception {
        // Goodreads sends an unknown ISBN to its search page.
        mockIsbnLookup("https://www.goodreads.com/search?q=9785992215137");
        mockHttpClientResponse(SEARCH_URL, 200, "[]");

        assertThat(parser.fetchMetadata(Book.builder().build(), darkWorldRequest())).isEmpty();
        assertThat(requestsTo(GRAPHQL_URL)).isEmpty();
    }

    @Test
    void isbnWithWrongCheckDigitIsNotLookedUp() throws Exception {
        mockHttpClientResponse(SEARCH_URL, 200, "[]");

        parser.fetchMetadata(Book.builder().build(),
                FetchMetadataRequest.builder().isbn("9785992215130").title("Интриги темного мира").build());

        assertThat(requestsTo(ISBN_URL)).isEmpty();
    }

    @Test
    void oneSearchTakesOneDetailsRequest() throws Exception {
        mockSettings(true);
        mockIsbnLookup("https://www.goodreads.com/book/show/20341995");
        mockHttpClientResponse(SEARCH_URL, 200, "["
                + searchEntry("20341995", "Интриги темного мира", "Вера Чиркова") + ","
                + searchEntry("220349911", "Интриги темного мира", "Вера Чиркова") + "]");
        mockBooks(book("Интриги темного мира", "Вера Чиркова", "9785992215137"),
                book("Интриги темного мира", "Вера Чиркова", null));

        List<BookMetadata> results = parser.fetchMetadata(Book.builder().build(), darkWorldRequest());

        // Goodreads refuses details after about six requests in five minutes.
        assertThat(requestsTo(GRAPHQL_URL)).hasSize(1);
        assertThat(results).extracting(BookMetadata::getGoodreadsId).containsExactly("20341995", "220349911");
    }

    @Test
    void missingBookDoesNotHideTheOthers() throws Exception {
        mockSettings(true);
        mockHttpClientResponse(SEARCH_URL, 200, "["
                + searchEntry("1", "Интриги темного мира", "Вера Чиркова") + ","
                + searchEntry("2", "Интриги темного мира", "Вера Чиркова") + "]");
        mockBooks(null, book("Интриги темного мира", "Вера Чиркова", null));

        List<BookMetadata> results = parser.fetchMetadata(Book.builder().build(),
                FetchMetadataRequest.builder().title("Интриги темного мира").author("Вера Чиркова").build());

        assertThat(results).extracting(BookMetadata::getGoodreadsId).containsExactly("2");
    }

    @Test
    void titleSearchSkipsBooksOfOtherAuthors() throws Exception {
        mockHttpClientResponse(SEARCH_URL, 200, "["
                + searchEntry("1", "Проникновение", "Иван Другой") + "]");

        List<BookMetadata> results = parser.fetchMetadata(Book.builder().build(),
                FetchMetadataRequest.builder().title("Проникновение").author("Марина Суржевская").build());

        assertThat(results).isEmpty();
        assertThat(requestsTo(GRAPHQL_URL)).isEmpty();
    }

    @Test
    void romanizedIsbnEditionComesAfterTheRussianOne() throws Exception {
        mockSettings(true);
        mockIsbnLookup("https://www.goodreads.com/book/show/10");
        mockHttpClientResponse(SEARCH_URL, 200, "[" + searchEntry("20", "Гарпия в Академии", "Марина Блинова") + "]");
        mockBooks(book("Garpiya v Akademii", "Blinova M.", "9785992215137"),
                book("Гарпия в Академии", "Марина Блинова", null));

        BookMetadata top = parser.fetchTopMetadata(Book.builder().build(),
                FetchMetadataRequest.builder().isbn("9785992215137").title("Гарпия в Академии").author("Марина Блинова").build());

        assertThat(top.getTitle()).isEqualTo("Гарпия в Академии");
    }

    @Test
    void requestLimitIsLoggedOnceAsWarning() throws Exception {
        mockHttpClientResponse(GRAPHQL_URL, 200,
                "{\"errors\":[{\"errorType\":\"WAFForbiddenException\",\"message\":\"403 Forbidden\"}]}");

        try (LogCapture logs = new LogCapture(GoodReadsParser.class)) {
            assertThat(parser.fetchDetailedMetadata("20341995")).isNull();

            assertThat(logs.messages(Level.WARN)).singleElement().asString().contains("request limit");
            assertThat(logs.messages(Level.ERROR)).isEmpty();
        }
        assertThat(requestsTo(GRAPHQL_URL)).hasSize(1);
    }
}
