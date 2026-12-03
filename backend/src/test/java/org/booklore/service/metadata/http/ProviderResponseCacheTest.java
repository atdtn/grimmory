package org.booklore.service.metadata.http;

import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ProviderResponseCacheTest {

    private static final HostPolicy CACHED = HostPolicy.builder()
            .name("Test")
            .cacheTtl(HostPolicy.searchOrDetail(url -> url.contains("/book/")))
            .build();

    private final HttpClient httpClient = mock(HttpClient.class);
    private final List<HttpRequest> requests = new CopyOnWriteArrayList<>();
    private final AtomicLong nanos = new AtomicLong();

    @Test
    void aRepeatedPageComesFromTheCache() throws Exception {
        answer(response(200, "page"));
        ScrapingHttpClient client = new ScrapingHttpClient(httpClient, enabledCache());

        assertThat(client.getBody(CACHED, "https://site.test/search?q=1", Map.of())).isEqualTo("page");
        assertThat(client.getBody(CACHED, "https://site.test/search?q=1", Map.of())).isEqualTo("page");

        assertThat(requests).hasSize(1);
    }

    @Test
    void aDisabledCacheKeepsNothing() throws Exception {
        answer(response(200, "page"));
        ScrapingHttpClient client = new ScrapingHttpClient(httpClient, new ProviderResponseCache(false));

        client.getBody(CACHED, "https://site.test/search?q=1", Map.of());
        client.getBody(CACHED, "https://site.test/search?q=1", Map.of());

        assertThat(requests).hasSize(2);
    }

    @Test
    void aPolicyWithoutLifetimeIsNotCached() throws Exception {
        answer(response(200, "page"));
        ScrapingHttpClient client = new ScrapingHttpClient(httpClient, enabledCache());
        HostPolicy uncached = HostPolicy.builder().name("Test").build();

        client.getBody(uncached, "https://site.test/search?q=1", Map.of());
        client.getBody(uncached, "https://site.test/search?q=1", Map.of());

        assertThat(requests).hasSize(2);
    }

    @Test
    void errorsAndRejectedPagesAreNotCached() throws Exception {
        answer(response(400, ""), response(200, "Слишком много запросов"), response(200, "page"));
        ScrapingHttpClient client = new ScrapingHttpClient(httpClient, enabledCache());
        HostPolicy policy = CACHED.toBuilder().cacheable(body -> !body.contains("Слишком много")).build();

        assertThat(client.getBody(policy, "https://site.test/search?q=1", Map.of())).isNull();
        assertThat(client.getBody(policy, "https://site.test/search?q=1", Map.of())).isEqualTo("Слишком много запросов");
        assertThat(client.getBody(policy, "https://site.test/search?q=1", Map.of())).isEqualTo("page");
        assertThat(client.getBody(policy, "https://site.test/search?q=1", Map.of())).isEqualTo("page");

        assertThat(requests).hasSize(3);
    }

    @Test
    void searchPagesExpireAfterADayAndBookPagesAfterAWeek() throws Exception {
        answer(response(200, "page"));
        ScrapingHttpClient client = new ScrapingHttpClient(httpClient, enabledCache());
        String search = "https://site.test/search?q=1";
        String book = "https://site.test/book/1";

        client.getBody(CACHED, search, Map.of());
        client.getBody(CACHED, book, Map.of());
        nanos.addAndGet(Duration.ofHours(25).toNanos());
        client.getBody(CACHED, search, Map.of());
        client.getBody(CACHED, book, Map.of());
        assertThat(requests).hasSize(3);

        nanos.addAndGet(Duration.ofDays(7).toNanos());
        client.getBody(CACHED, book, Map.of());
        assertThat(requests).hasSize(4);
    }

    @Test
    void postsAreKeyedByTheirBody() throws Exception {
        answer(response(200, "{}"));
        ScrapingHttpClient client = new ScrapingHttpClient(httpClient, enabledCache());
        HostPolicy graphql = HostPolicy.builder().name("Test").cacheTtl(url -> HostPolicy.DETAIL_TTL).build();

        client.postJson(graphql, "https://api.test/graphql", "{\"id\":1}", Map.of());
        client.postJson(graphql, "https://api.test/graphql", "{\"id\":2}", Map.of());
        client.postJson(graphql, "https://api.test/graphql", "{\"id\":1}", Map.of());

        assertThat(requests).hasSize(2);
    }

    @Test
    void withoutBodyOnlyTheFinalUriIsKept() throws Exception {
        HttpResponse<String> redirected = response(200, "large page");
        when(redirected.uri()).thenReturn(URI.create("https://site.test/book/show/7"));
        answer(redirected);
        ScrapingHttpClient client = new ScrapingHttpClient(httpClient, enabledCache());
        HostPolicy isbn = CACHED.toBuilder().cacheBody(false).build();

        client.get(isbn, "https://site.test/isbn/1", Map.of());
        ScrapingHttpClient.Response cached = client.get(isbn, "https://site.test/isbn/1", Map.of());

        assertThat(requests).hasSize(1);
        assertThat(cached.uri()).isEqualTo(URI.create("https://site.test/book/show/7"));
        assertThat(cached.body()).isNull();
    }

    @Test
    void theSizeLimitEvictsPages() {
        ProviderResponseCache cache = new ProviderResponseCache(true, 10_000L, nanos::get);
        java.util.Random random = new java.util.Random(1);
        for (int i = 0; i < 10; i++) {
            // Random text does not compress: about 4 KB per page.
            String page = random.ints(4_000, 'a', 'z' + 1)
                    .collect(StringBuilder::new, StringBuilder::appendCodePoint, StringBuilder::append).toString();
            cache.put("GET https://site.test/" + i,
                    new ScrapingHttpClient.Response(200, page, null, null), HostPolicy.SEARCH_TTL, true);
        }
        cache.cleanUp();

        assertThat(cache.size()).isLessThanOrEqualTo(3);
    }

    @Test
    void pagesAreWeighedCompressed() throws Exception {
        String page = "<div class=\"book\">Мастер и Маргарита</div>\n".repeat(20_000);
        answer(response(200, page));
        ProviderResponseCache cache = new ProviderResponseCache(true, 200_000L, nanos::get);
        ScrapingHttpClient client = new ScrapingHttpClient(httpClient, cache);

        client.getBody(CACHED, "https://site.test/book/1", Map.of());
        cache.cleanUp();

        assertThat(page.length() * 2L).isGreaterThan(1_000_000L);
        assertThat(cache.size()).isEqualTo(1);
        assertThat(client.getBody(CACHED, "https://site.test/book/1", Map.of())).isEqualTo(page);
        assertThat(requests).hasSize(1);
    }

    private ProviderResponseCache enabledCache() {
        return new ProviderResponseCache(true, ProviderResponseCache.MAX_BYTES, nanos::get);
    }

    @SafeVarargs
    private void answer(HttpResponse<String>... responses) throws Exception {
        List<HttpResponse<String>> queue = new CopyOnWriteArrayList<>(List.of(responses));
        when(httpClient.<String>send(any(HttpRequest.class), any())).thenAnswer(invocation -> {
            requests.add(invocation.getArgument(0));
            return queue.size() > 1 ? queue.removeFirst() : queue.getFirst();
        });
    }

    @SuppressWarnings("unchecked")
    private static HttpResponse<String> response(int status, String body) {
        HttpResponse<String> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(status);
        when(response.body()).thenReturn(body);
        when(response.headers()).thenReturn(HttpHeaders.of(Map.of(), (name, value) -> true));
        return response;
    }
}
