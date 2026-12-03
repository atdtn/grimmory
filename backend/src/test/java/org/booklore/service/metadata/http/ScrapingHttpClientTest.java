package org.booklore.service.metadata.http;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ScrapingHttpClientTest {

    private static final HostPolicy POLICY = HostPolicy.builder().name("Test").build();

    private final HttpClient httpClient = mock(HttpClient.class);
    private final List<HttpRequest> requests = new CopyOnWriteArrayList<>();

    @Test
    void retriesTooManyRequestsAndReturnsTheBody() throws Exception {
        answer(response(429, "", Map.of("Retry-After", List.of("0"))), response(200, "page", Map.of()));
        ScrapingHttpClient client = new ScrapingHttpClient(httpClient);

        assertThat(client.getBody(POLICY, "https://site.test/a", Map.of())).isEqualTo("page");
        assertThat(requests).hasSize(2);
    }

    @Test
    void doesNotRetryOtherErrors() throws Exception {
        answer(response(400, "", Map.of()));
        ScrapingHttpClient client = new ScrapingHttpClient(httpClient);

        assertThat(client.getBody(POLICY, "https://site.test/a", Map.of())).isNull();
        assertThat(requests).hasSize(1);
    }

    @Test
    void notFoundIsNotRetried() throws Exception {
        answer(response(404, "", Map.of()));
        ScrapingHttpClient client = new ScrapingHttpClient(httpClient);

        assertThat(client.getBody(POLICY, "https://site.test/a", Map.of())).isNull();
        assertThat(requests).hasSize(1);
    }

    @Test
    void retryStatusesComeFromThePolicy() throws Exception {
        answer(response(403, "", Map.of()), response(200, "page", Map.of()));
        HostPolicy noForbiddenRetry = POLICY.toBuilder().retryStatus(status -> status == 429).build();
        ScrapingHttpClient client = new ScrapingHttpClient(httpClient);

        assertThat(client.getBody(noForbiddenRetry, "https://site.test/a", Map.of())).isNull();
        assertThat(requests).hasSize(1);
    }

    @Test
    void givesUpAfterMaxAttempts() throws Exception {
        HttpResponse<String> unavailable = response(503, "", Map.of("Retry-After", List.of("0")));
        answer(unavailable, unavailable, unavailable, response(200, "page", Map.of()));
        ScrapingHttpClient client = new ScrapingHttpClient(httpClient);

        assertThat(client.getBody(POLICY, "https://site.test/a", Map.of())).isNull();
        assertThat(requests).hasSize(3);
    }

    @Test
    void retryAfterAcceptsSecondsAndHttpDate() {
        String inTwoSeconds = DateTimeFormatter.RFC_1123_DATE_TIME
                .format(ZonedDateTime.now(ZoneOffset.UTC).plusSeconds(2));

        assertThat(ScrapingHttpClient.retryDelayMillis("3", 1)).isEqualTo(3_000L);
        assertThat(ScrapingHttpClient.retryDelayMillis(inTwoSeconds, 1)).isBetween(1_000L, 2_500L);
        assertThat(ScrapingHttpClient.retryDelayMillis("not-a-date", 2)).isEqualTo(2_000L);
        assertThat(ScrapingHttpClient.retryDelayMillis(null, 1)).isEqualTo(1_000L);
    }

    @Test
    void sendsPolicyHeadersAndLetsTheCallOverrideThem() throws Exception {
        answer(response(200, "page", Map.of()));
        HostPolicy withHeaders = POLICY.toBuilder()
                .headers(Map.of("User-Agent", "agent", "Accept", "text/html"))
                .timeout(Duration.ofSeconds(7))
                .build();
        ScrapingHttpClient client = new ScrapingHttpClient(httpClient);

        client.getBody(withHeaders, "https://site.test/a", Map.of("Accept", "application/json"));

        HttpRequest request = requests.getFirst();
        assertThat(request.headers().firstValue("User-Agent")).hasValue("agent");
        assertThat(request.headers().allValues("Accept")).containsExactly("application/json");
        assertThat(request.timeout()).hasValue(Duration.ofSeconds(7));
    }

    @Test
    void postsJson() throws Exception {
        answer(response(200, "{}", Map.of()));
        ScrapingHttpClient client = new ScrapingHttpClient(httpClient);

        ScrapingHttpClient.Response response =
                client.postJson(POLICY, "https://site.test/graphql", "{\"q\":1}", Map.of("x-api-key", "k"));

        assertThat(response.status()).isEqualTo(200);
        HttpRequest request = requests.getFirst();
        assertThat(request.method()).isEqualTo("POST");
        assertThat(request.headers().firstValue("Content-Type")).hasValue("application/json");
        assertThat(request.headers().firstValue("x-api-key")).hasValue("k");
    }

    @Test
    void keepsCookiesWhenThePolicyAsks() throws Exception {
        answer(response(200, "a", Map.of("Set-Cookie", List.of("sid=1; Path=/; HttpOnly"))),
                response(200, "b", Map.of()));
        ScrapingHttpClient client = new ScrapingHttpClient(httpClient);
        HostPolicy withCookies = POLICY.toBuilder().cookies(true).build();

        client.getBody(withCookies, "https://site.test/a", Map.of());
        client.getBody(withCookies, "https://site.test/b", Map.of());

        assertThat(requests.get(0).headers().firstValue("Cookie")).isEmpty();
        assertThat(requests.get(1).headers().firstValue("Cookie")).hasValue("sid=1");
    }

    @Test
    void ignoresCookiesWhenThePolicyDoesNot() throws Exception {
        answer(response(200, "a", Map.of("Set-Cookie", List.of("sid=1"))), response(200, "b", Map.of()));
        ScrapingHttpClient client = new ScrapingHttpClient(httpClient);

        client.getBody(POLICY, "https://site.test/a", Map.of());
        client.getBody(POLICY, "https://site.test/b", Map.of());

        assertThat(requests.get(1).headers().firstValue("Cookie")).isEmpty();
    }

    @Test
    void cookiesFromAFailedAttemptAreSentOnTheRetry() throws Exception {
        answer(response(403, "", Map.of("Set-Cookie", List.of("__cf_bm=abc; Path=/"), "Retry-After", List.of("0"))),
                response(200, "page", Map.of()));
        ScrapingHttpClient client = new ScrapingHttpClient(httpClient);

        client.getBody(POLICY.toBuilder().cookies(true).build(), "https://site.test/a", Map.of());

        assertThat(requests.get(1).headers().firstValue("Cookie")).hasValue("__cf_bm=abc");
    }

    @Test
    void cookiesExpireByMaxAgeAndByTheDefaultLifetime() throws Exception {
        AtomicLong now = new AtomicLong(1_000_000L);
        answer(response(200, "a", Map.of("Set-Cookie", List.of("short=1; Max-Age=60", "plain=2"))),
                response(200, "b", Map.of()),
                response(200, "c", Map.of()));
        ScrapingHttpClient client = new ScrapingHttpClient(httpClient, now::get);
        HostPolicy withCookies = POLICY.toBuilder().cookies(true).cookieTtl(Duration.ofMinutes(30)).build();

        client.getBody(withCookies, "https://site.test/a", Map.of());
        now.addAndGet(61_000L);
        client.getBody(withCookies, "https://site.test/b", Map.of());
        now.addAndGet(Duration.ofMinutes(30).toMillis());
        client.getBody(withCookies, "https://site.test/c", Map.of());

        assertThat(requests.get(1).headers().firstValue("Cookie")).hasValue("plain=2");
        assertThat(requests.get(2).headers().firstValue("Cookie")).isEmpty();
    }

    @Test
    void maxAgeZeroRemovesACookie() throws Exception {
        answer(response(200, "a", Map.of("Set-Cookie", List.of("sid=1"))),
                response(200, "b", Map.of("Set-Cookie", List.of("sid=; Max-Age=0"))),
                response(200, "c", Map.of()));
        ScrapingHttpClient client = new ScrapingHttpClient(httpClient);
        HostPolicy withCookies = POLICY.toBuilder().cookies(true).build();

        client.getBody(withCookies, "https://site.test/a", Map.of());
        client.getBody(withCookies, "https://site.test/b", Map.of());
        client.getBody(withCookies, "https://site.test/c", Map.of());

        assertThat(requests.get(2).headers().firstValue("Cookie")).isEmpty();
    }

    @Test
    void cookieValuesThatCannotBeHeadersAreDropped() throws Exception {
        answer(response(200, "a", Map.of("Set-Cookie", List.of("bad=x\u0001y"))), response(200, "b", Map.of()));
        ScrapingHttpClient client = new ScrapingHttpClient(httpClient);
        HostPolicy withCookies = POLICY.toBuilder().cookies(true).build();

        client.getBody(withCookies, "https://site.test/a", Map.of());
        client.getBody(withCookies, "https://site.test/b", Map.of());

        assertThat(requests.get(1).headers().firstValue("Cookie")).isEmpty();
    }

    @Test
    void challengeCookiesAreAppliedAndTheRequestRepeatedAtOnce() throws Exception {
        answer(response(503, "challenge", Map.of("Retry-After", List.of("30"))), response(200, "page", Map.of()));
        HostPolicy challenged = POLICY.toBuilder()
                .challengeCookies(body -> body.equals("challenge") ? Map.of("rg_h", "token") : Map.of())
                .build();
        ScrapingHttpClient client = new ScrapingHttpClient(httpClient);

        long started = System.nanoTime();
        String body = client.getBody(challenged, "https://site.test/a", Map.of());

        assertThat(body).isEqualTo("page");
        assertThat(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)).isLessThan(5_000L);
        assertThat(requests.get(1).headers().firstValue("Cookie")).hasValue("rg_h=token");
    }

    @Test
    void theSameChallengeAgainDropsTheCookies() throws Exception {
        HttpResponse<String> challenge = response(503, "challenge", Map.of("Retry-After", List.of("0")));
        answer(challenge, challenge, response(200, "page", Map.of()));
        HostPolicy challenged = POLICY.toBuilder()
                .challengeCookies(body -> body.equals("challenge") ? Map.of("rg_h", "token") : Map.of())
                .build();
        ScrapingHttpClient client = new ScrapingHttpClient(httpClient);

        assertThat(client.getBody(challenged, "https://site.test/a", Map.of())).isEqualTo("page");
        assertThat(requests.get(1).headers().firstValue("Cookie")).hasValue("rg_h=token");
        assertThat(requests.get(2).headers().firstValue("Cookie")).isEmpty();
    }

    @Test
    void retriesABodyThePolicyRejects() throws Exception {
        answer(response(200, "Just a moment...", Map.of("Retry-After", List.of("0"))), response(200, "page", Map.of()));
        HostPolicy cloudflare = POLICY.toBuilder().retryBody(body -> body.contains("Just a moment")).build();
        ScrapingHttpClient client = new ScrapingHttpClient(httpClient);

        assertThat(client.getBody(cloudflare, "https://site.test/a", Map.of())).isEqualTo("page");
    }

    @Test
    void aRejectedBodyOnTheLastAttemptIsNoPage() throws Exception {
        HttpResponse<String> check = response(200, "Just a moment...", Map.of("Retry-After", List.of("0")));
        answer(check, check, check);
        HostPolicy cloudflare = POLICY.toBuilder().retryBody(body -> body.contains("Just a moment")).build();
        ScrapingHttpClient client = new ScrapingHttpClient(httpClient);

        assertThat(client.getBody(cloudflare, "https://site.test/a", Map.of())).isNull();
        assertThat(requests).hasSize(3);
    }

    @Test
    void networkErrorsAreRetried() throws Exception {
        when(httpClient.<String>send(any(HttpRequest.class), any()))
                .thenThrow(new IOException("reset"))
                .thenReturn(response(200, "page", Map.of()));
        ScrapingHttpClient client = new ScrapingHttpClient(httpClient);

        assertThat(client.getBody(POLICY, "https://site.test/a", Map.of())).isEqualTo("page");
    }

    @Test
    void waitsTheIntervalBetweenRequestsToOneHost() throws Exception {
        answer(response(200, "a", Map.of()), response(200, "b", Map.of()));
        HostPolicy slow = POLICY.toBuilder().minIntervalMs(150L).build();
        ScrapingHttpClient client = new ScrapingHttpClient(httpClient);

        long started = System.nanoTime();
        client.getBody(slow, "https://site.test/a", Map.of());
        client.getBody(slow, "https://site.test/b", Map.of());

        assertThat(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)).isGreaterThanOrEqualTo(140L);
    }

    @Test
    void anotherHostDoesNotWait() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        when(httpClient.<String>send(any(HttpRequest.class), any())).thenAnswer(invocation -> {
            HttpRequest request = invocation.getArgument(0);
            requests.add(request);
            if (request.uri().getHost().equals("slow.test")) {
                release.await(5, TimeUnit.SECONDS);
            }
            return response(200, request.uri().getHost(), Map.of());
        });
        ScrapingHttpClient client = new ScrapingHttpClient(httpClient);

        Thread slow = Thread.ofVirtual().start(() -> client.getBody(POLICY, "https://slow.test/a", Map.of()));
        awaitRequests(1);
        String other = client.getBody(POLICY, "https://fast.test/a", Map.of());
        release.countDown();
        slow.join();

        assertThat(other).isEqualTo("fast.test");
    }

    @Test
    void backgroundRequestsYieldToInteractiveOnes() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        List<String> order = Collections.synchronizedList(new ArrayList<>());
        when(httpClient.<String>send(any(HttpRequest.class), any())).thenAnswer(invocation -> {
            HttpRequest request = invocation.getArgument(0);
            requests.add(request);
            order.add(request.uri().getPath());
            if (request.uri().getPath().equals("/first")) {
                release.await(5, TimeUnit.SECONDS);
            }
            return response(200, "page", Map.of());
        });
        ScrapingHttpClient client = new ScrapingHttpClient(httpClient);

        Thread first = Thread.ofVirtual().start(() -> client.getBody(POLICY, "https://site.test/first", Map.of()));
        awaitRequests(1);
        Thread background = Thread.ofVirtual().start(() -> ScrapingHttpClient.runInBackground(
                () -> client.getBody(POLICY, "https://site.test/background", Map.of())));
        awaitWaiting(background);
        Thread interactive = Thread.ofVirtual().start(
                () -> client.getBody(POLICY, "https://site.test/interactive", Map.of()));
        awaitWaiting(interactive);
        release.countDown();
        first.join();
        background.join();
        interactive.join();

        assertThat(order).containsExactly("/first", "/interactive", "/background");
    }

    @Test
    void backgroundMarkEndsWithTheWork() {
        assertThat(ScrapingHttpClient.isBackground()).isFalse();
        assertThat(ScrapingHttpClient.inBackground(ScrapingHttpClient::isBackground)).isTrue();
        assertThat(ScrapingHttpClient.isBackground()).isFalse();
    }

    @Test
    void interruptedWaitGivesNoPage() throws Exception {
        answer(response(200, "a", Map.of()));
        HostPolicy slow = POLICY.toBuilder().minIntervalMs(60_000L).build();
        ScrapingHttpClient client = new ScrapingHttpClient(httpClient);
        client.getBody(slow, "https://site.test/a", Map.of());

        String[] result = {"not set"};
        Thread waiting = Thread.ofVirtual().start(() -> result[0] = client.getBody(slow, "https://site.test/b", Map.of()));
        awaitWaiting(waiting);
        waiting.interrupt();
        waiting.join(5_000L);

        assertThat(result[0]).isNull();
        assertThat(requests).hasSize(1);
    }

    @Test
    void pauseDelaysTheNextRequestToTheHost() throws Exception {
        answer(response(200, "a", Map.of()));
        ScrapingHttpClient client = new ScrapingHttpClient(httpClient);

        long started = System.nanoTime();
        client.pause("https://site.test/search", 150L);
        client.getBody(POLICY, "https://site.test/a", Map.of());

        assertThat(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)).isGreaterThanOrEqualTo(140L);
    }

    @Test
    void responseKeepsTheFinalUri() throws Exception {
        HttpResponse<String> redirected = response(200, "", Map.of());
        when(redirected.uri()).thenReturn(URI.create("https://site.test/book/show/1"));
        answer(redirected);
        ScrapingHttpClient client = new ScrapingHttpClient(httpClient);

        assertThat(client.get(POLICY, "https://site.test/isbn/1", Map.of()).uri())
                .isEqualTo(URI.create("https://site.test/book/show/1"));
    }

    @SafeVarargs
    private void answer(HttpResponse<String>... responses) throws Exception {
        List<HttpResponse<String>> queue = new CopyOnWriteArrayList<>(List.of(responses));
        when(httpClient.<String>send(any(HttpRequest.class), any())).thenAnswer(invocation -> {
            requests.add(invocation.getArgument(0));
            return queue.size() > 1 ? queue.removeFirst() : queue.getFirst();
        });
    }

    private void awaitRequests(int count) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 5_000L;
        while (requests.size() < count && System.currentTimeMillis() < deadline) {
            Thread.sleep(5);
        }
        assertThat(requests).hasSizeGreaterThanOrEqualTo(count);
    }

    private static void awaitWaiting(Thread thread) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 5_000L;
        while (System.currentTimeMillis() < deadline) {
            Thread.State state = thread.getState();
            if (state == Thread.State.WAITING || state == Thread.State.TIMED_WAITING) {
                return;
            }
            Thread.sleep(5);
        }
        throw new AssertionError("thread did not start waiting");
    }

    @SuppressWarnings("unchecked")
    private static HttpResponse<String> response(int status, String body, Map<String, List<String>> headers) {
        HttpResponse<String> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(status);
        when(response.body()).thenReturn(body);
        when(response.headers()).thenReturn(HttpHeaders.of(headers, (name, value) -> true));
        return response;
    }

    @Test
    void aHostThatRefusesConnectionsTwiceIsSkippedForTenMinutes() throws Exception {
        // Every reading of this clock moves it 100 ms, so the retry pauses pass.
        AtomicLong now = new AtomicLong(1_000_000L);
        when(httpClient.<String>send(any(HttpRequest.class), any())).thenAnswer(invocation -> {
            requests.add(invocation.getArgument(0));
            if (requests.size() <= 2) {
                throw new java.net.http.HttpConnectTimeoutException("connect timed out");
            }
            return response(200, "page", Map.of());
        });
        ScrapingHttpClient client = new ScrapingHttpClient(httpClient, () -> now.getAndAdd(100L));

        assertThat(client.getBody(POLICY, "https://down.test/a", Map.of())).isNull();
        assertThat(requests).hasSize(2);
        assertThat(client.getBody(POLICY, "https://down.test/b", Map.of())).isNull();
        assertThat(requests).hasSize(2);

        now.addAndGet(ScrapingHttpClient.UNREACHABLE_PAUSE_MS);
        assertThat(client.getBody(POLICY, "https://down.test/c", Map.of())).isEqualTo("page");
    }

    @Test
    void aSlowResponseIsNotAConnectionFailure() throws Exception {
        when(httpClient.<String>send(any(HttpRequest.class), any()))
                .thenThrow(new java.net.http.HttpTimeoutException("request timed out"))
                .thenThrow(new java.net.http.HttpTimeoutException("request timed out"))
                .thenReturn(response(200, "page", Map.of()));
        ScrapingHttpClient client = new ScrapingHttpClient(httpClient);

        assertThat(client.getBody(POLICY, "https://slow.test/a", Map.of())).isEqualTo("page");
    }

    @Test
    void aSuccessfulConnectionResetsTheCount() throws Exception {
        when(httpClient.<String>send(any(HttpRequest.class), any()))
                .thenThrow(new java.net.ConnectException("refused"))
                .thenReturn(response(200, "page", Map.of()))
                .thenThrow(new java.net.ConnectException("refused"))
                .thenReturn(response(200, "again", Map.of()));
        ScrapingHttpClient client = new ScrapingHttpClient(httpClient);

        assertThat(client.getBody(POLICY, "https://flaky.test/a", Map.of())).isEqualTo("page");
        assertThat(client.getBody(POLICY, "https://flaky.test/b", Map.of())).isEqualTo("again");
    }
}
