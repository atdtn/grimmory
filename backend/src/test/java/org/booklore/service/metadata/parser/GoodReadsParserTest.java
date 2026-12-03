
package org.booklore.service.metadata.parser;

import org.booklore.model.dto.Book;
import org.booklore.model.dto.BookMetadata;
import org.booklore.model.dto.request.FetchMetadataRequest;
import org.booklore.model.dto.settings.AppSettings;
import org.booklore.model.dto.settings.MetadataProviderSettings;
import org.booklore.model.dto.settings.MetadataPublicReviewsSettings;
import org.booklore.model.enums.MetadataProvider;
import org.booklore.service.appsettings.AppSettingService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.InputStream;
import java.net.http.HttpClient;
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
        mockHttpClientResponse("https://kxbwmqov6jgg3daaamb744ycu4.appsync-api.us-east-1.amazonaws.com/graphql", 200, exampleGraphqlResponseFixture);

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
        mockHttpClientResponse("https://kxbwmqov6jgg3daaamb744ycu4.appsync-api.us-east-1.amazonaws.com/graphql", 200, exampleGraphqlResponseFixture);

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

    @SuppressWarnings("unchecked")
    private void mockIsbnLookup(String landingUrl) throws Exception {
        HttpResponse<Void> response = (HttpResponse<Void>) mock(HttpResponse.class);
        when(response.uri()).thenReturn(java.net.URI.create(landingUrl));
        when(httpClient.<Void>send(argThat(r -> r != null && r.uri().toString().startsWith(ISBN_URL)), any()))
                .thenReturn(response);
    }

    private long requestsTo(String urlPrefix) throws Exception {
        return mockingDetails(httpClient).getInvocations().stream()
                .filter(invocation -> invocation.getMethod().getName().equals("send"))
                .map(invocation -> (java.net.http.HttpRequest) invocation.getArgument(0))
                .filter(request -> request.uri().toString().startsWith(urlPrefix))
                .count();
    }

    @Test
    void isbnResultOfAnotherBookIsDropped() throws Exception {
        mockSettings(true);
        // The ISBN lands on "A Clockwork Orange" while the library book is Russian.
        mockIsbnLookup("https://www.goodreads.com/book/show/41817486-a-clockwork-orange");
        mockHttpClientResponse(GRAPHQL_URL, 200, exampleGraphqlResponseFixture);
        mockHttpClientResponse("https://www.goodreads.com/book/auto_complete", 200, "[]");

        List<BookMetadata> results = parser.fetchMetadata(Book.builder().build(),
                FetchMetadataRequest.builder()
                        .isbn("9780393341768")
                        .title("Королева согласна (СИ)")
                        .author("Маргарита Ардо")
                        .build());

        assertThat(results).isEmpty();
    }

    @Test
    void matchingIsbnResultIsReturnedOnce() throws Exception {
        mockSettings(true);
        mockIsbnLookup("https://www.goodreads.com/book/show/41817486-a-clockwork-orange");
        mockHttpClientResponse(GRAPHQL_URL, 200, exampleGraphqlResponseFixture);
        // The title search finds the same book id again.
        mockHttpClientResponse("https://www.goodreads.com/book/auto_complete", 200, exampleSearchJsonFixture);

        List<BookMetadata> results = parser.fetchMetadata(Book.builder().build(),
                FetchMetadataRequest.builder()
                        .isbn("978-0-393-34176-8")
                        .title("A Clockwork Orange")
                        .author("Anthony Burgess")
                        .build());

        // The ISBN result comes first and the title search does not repeat it.
        assertThat(results.getFirst().getGoodreadsId()).isEqualTo("41817486");
        assertThat(results).extracting(BookMetadata::getGoodreadsId).containsOnlyOnce("41817486");
    }

    @Test
    void isbnWithWrongCheckDigitIsNotLookedUp() throws Exception {
        mockHttpClientResponse("https://www.goodreads.com/book/auto_complete", 200, "[]");

        parser.fetchMetadata(Book.builder().build(),
                FetchMetadataRequest.builder().isbn("9780393341760").title("A Clockwork Orange").build());

        assertThat(requestsTo(ISBN_URL)).isZero();
    }

    @Test
    void unknownIsbnDoesNotQueryBookDetails() throws Exception {
        // Goodreads sends an unknown ISBN to its search page.
        mockIsbnLookup("https://www.goodreads.com/search?q=9780393341768");
        mockHttpClientResponse("https://www.goodreads.com/book/auto_complete", 200, "[]");

        List<BookMetadata> results = parser.fetchMetadata(Book.builder().build(),
                FetchMetadataRequest.builder().isbn("9780393341768").title("A Clockwork Orange").build());

        assertThat(results).isEmpty();
        assertThat(requestsTo(GRAPHQL_URL)).isZero();
    }

    @Test
    void isbnRedirectWithoutSlugKeepsTheWholeId() throws Exception {
        mockSettings(true);
        // Seen live: /book/isbn/9780393341768 -> /book/show/41817486 (no slug).
        mockIsbnLookup("https://www.goodreads.com/book/show/41817486");
        mockHttpClientResponse(GRAPHQL_URL, 200, exampleGraphqlResponseFixture);

        BookMetadata result = parser.fetchTopMetadata(Book.builder().build(),
                FetchMetadataRequest.builder().isbn("9780393341768").title("A Clockwork Orange").author("Anthony Burgess").build());

        assertThat(result).isNotNull();
        assertThat(result.getGoodreadsId()).isEqualTo("41817486");
    }

    @Test
    void detailsKeepSpecificGenresInOrderAndTheUtcPublicationDay() throws Exception {
        mockSettings(true);
        mockHttpClientResponse(GRAPHQL_URL, 200, exampleGraphqlResponseFixture);

        BookMetadata result = parser.fetchDetailedMetadata("41817486");

        // Fixture genres: Classics, Fiction, Science Fiction, Dystopia, Literature.
        assertThat(result.getCategories()).containsExactly("Science Fiction", "Dystopia");
        // Fixture publicationTime 1426896000000 is 2015-03-21T00:00:00Z.
        assertThat(result.getPublishedDate()).isEqualTo(java.time.LocalDate.of(2015, 3, 21));
    }

    @Test
    void seriesPositionTakesTheFirstNumber() throws Exception {
        mockSettings(true);
        String withSeries = exampleGraphqlResponseFixture.replace("\"bookSeries\": []",
                "\"bookSeries\":[{\"userPosition\":\"1-3\",\"series\":{\"title\":\"Конгрегация\"}}]");
        assertThat(withSeries).isNotEqualTo(exampleGraphqlResponseFixture);
        mockHttpClientResponse(GRAPHQL_URL, 200, withSeries);

        BookMetadata result = parser.fetchDetailedMetadata("41817486");

        assertThat(result.getSeriesName()).isEqualTo("Конгрегация");
        assertThat(result.getSeriesNumber()).isEqualTo(1f);
    }

    @Test
    @SuppressWarnings("unchecked")
    void graphqlTooManyRequestsIsRetried() throws Exception {
        mockSettings(true);
        HttpResponse<String> tooMany = getMockResponse(429, "");
        HttpResponse<String> ok = getMockResponse(200, exampleGraphqlResponseFixture);
        when(httpClient.<String>send(argThat(r -> r != null && r.uri().toString().startsWith(GRAPHQL_URL)), any()))
                .thenReturn(tooMany, ok);

        BookMetadata metadata = parser.fetchDetailedMetadata("41817486");

        assertThat(metadata).isNotNull();
        assertThat(requestsTo(GRAPHQL_URL)).isEqualTo(2);
    }

    @Test
    void graphqlRefusedKeyIsNotRetried() throws Exception {
        mockHttpClientResponse(GRAPHQL_URL, 403, "{\"message\":\"Forbidden\"}");

        assertThat(parser.fetchDetailedMetadata("41817486")).isNull();
        assertThat(requestsTo(GRAPHQL_URL)).isEqualTo(1);
    }
}
