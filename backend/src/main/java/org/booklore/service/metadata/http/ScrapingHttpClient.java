package org.booklore.service.metadata.http;

import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.net.ConnectException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * HTTP for the metadata providers that read sites: one request at a time per
 * host with a pause after it, retries with Retry-After, a cookie jar and the
 * session challenge, all set by a {@link HostPolicy}. Hosts do not wait for
 * each other. A request made inside {@link #runInBackground} (metadata
 * refresh) lets waiting interactive requests (manual search) go first.
 */
@Slf4j
public class ScrapingHttpClient {

    public record Response(int status, String body, URI uri, HttpHeaders headers) {
        public boolean isSuccess() {
            return status >= 200 && status < 300;
        }
    }

    private static final ThreadLocal<Boolean> BACKGROUND = ThreadLocal.withInitial(() -> false);
    private static final long SUMMARY_INTERVAL_MS = Duration.ofMinutes(10).toMillis();
    /** Connection failures in a row after which a host gets no requests for {@link #UNREACHABLE_PAUSE_MS}. */
    static final int UNREACHABLE_AFTER_FAILURES = 2;
    static final long UNREACHABLE_PAUSE_MS = Duration.ofMinutes(10).toMillis();

    private final HttpClient httpClient;
    private final ProviderResponseCache cache;
    private final LongSupplier clock;
    private final Map<String, HostState> hosts = new ConcurrentHashMap<>();

    public ScrapingHttpClient(HttpClient httpClient) {
        this(httpClient, ProviderResponseCache.disabled());
    }

    public ScrapingHttpClient(HttpClient httpClient, ProviderResponseCache cache) {
        this(httpClient, cache, System::currentTimeMillis);
    }

    ScrapingHttpClient(HttpClient httpClient, LongSupplier clock) {
        this(httpClient, ProviderResponseCache.disabled(), clock);
    }

    ScrapingHttpClient(HttpClient httpClient, ProviderResponseCache cache, LongSupplier clock) {
        this.httpClient = httpClient;
        this.cache = cache;
        this.clock = clock;
    }

    /** Runs the work with this thread's requests marked as background. */
    public static void runInBackground(Runnable work) {
        inBackground(() -> {
            work.run();
            return null;
        });
    }

    public static <T> T inBackground(Supplier<T> work) {
        boolean previous = BACKGROUND.get();
        BACKGROUND.set(true);
        try {
            return work.get();
        } finally {
            BACKGROUND.set(previous);
        }
    }

    public static boolean isBackground() {
        return BACKGROUND.get();
    }

    /** The body of a 2xx page, or null; failures are logged. */
    public String getBody(HostPolicy policy, String url, Map<String, String> headers) {
        Response response = get(policy, url, headers);
        if (response == null) {
            return null;
        }
        if (response.isSuccess()) {
            return response.body();
        }
        if (response.status() == 404) {
            log.debug("{} resource not found: {}", policy.getName(), url);
        } else {
            log.error("{} request failed with status {} for {}", policy.getName(), response.status(), url);
        }
        return null;
    }

    /**
     * The last response after retries, or null when there was none (network
     * error, interrupt) or the host kept sending a page its policy rejects.
     */
    public Response get(HostPolicy policy, String url, Map<String, String> headers) {
        return send(policy, URI.create(url), headers, null);
    }

    public Response postJson(HostPolicy policy, String url, String json, Map<String, String> headers) {
        Map<String, String> all = new LinkedHashMap<>(headers);
        all.putIfAbsent("Content-Type", "application/json");
        return send(policy, URI.create(url), all, json);
    }

    /** Holds back the next request to the URL's host for the given time (a site's own limit page). */
    public void pause(String url, long millis) {
        HostState state = state(URI.create(url));
        state.lock.lock();
        try {
            state.nextAllowedAt = Math.max(state.nextAllowedAt, clock.getAsLong() + millis);
        } finally {
            state.lock.unlock();
        }
    }

    private Response send(HostPolicy policy, URI uri, Map<String, String> headers, String postBody) {
        Duration ttl = policy.getCacheTtl().apply(uri.toString());
        String cacheKey = ttl == null ? null : (postBody == null ? "GET " + uri : "POST " + uri + " " + postBody);
        if (cacheKey != null) {
            Response cached = cache.get(cacheKey);
            if (cached != null) {
                log.debug("{} page from cache: {}", policy.getName(), uri);
                return cached;
            }
        }
        Response response = sendToHost(policy, uri, headers, postBody);
        if (cacheKey != null && response != null && response.isSuccess()
                && policy.getCacheable().test(response.body())) {
            cache.put(cacheKey, response, ttl, policy.isCacheBody());
        }
        return response;
    }

    private Response sendToHost(HostPolicy policy, URI uri, Map<String, String> headers, String postBody) {
        HostState state = state(uri);
        String name = policy.getName();
        int maxAttempts = Math.max(1, policy.getMaxAttempts());
        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            if (isUnreachable(state)) {
                log.debug("{} is treated as unreachable, skipping {}", name, uri);
                return null;
            }
            if (!acquire(state)) {
                log.warn("{} request interrupted", name);
                return null;
            }
            long started = clock.getAsLong();
            Response response;
            try {
                HttpResponse<String> raw = httpClient.send(buildRequest(policy, state, uri, headers, postBody),
                        HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
                response = new Response(raw.statusCode(), raw.body(), raw.uri(), raw.headers());
            } catch (IOException e) {
                release(state, policy, started, 0);
                if (connectionFailed(state, policy, e)) {
                    return null;
                }
                if (attempt < maxAttempts) {
                    log.warn("{} request failed (attempt {}/{}): {}", name, attempt, maxAttempts, e.getMessage());
                    retried(state);
                    pause(state, 1000L * attempt);
                    continue;
                }
                log.error("Failed to query {} after {} attempts", name, maxAttempts, e);
                return null;
            } catch (InterruptedException e) {
                release(state, policy, started, 0);
                Thread.currentThread().interrupt();
                log.warn("{} request interrupted", name);
                return null;
            }
            release(state, policy, started, response.status());
            connected(state);
            if (policy.isCookies()) {
                storeCookies(state, policy, response.headers());
            }

            boolean rejectedBody = response.isSuccess() && policy.getRetryBody().test(response.body());
            if (response.isSuccess() && !rejectedBody) {
                return response;
            }
            if (!response.isSuccess() && applyChallenge(state, policy, response.body())) {
                if (attempt < maxAttempts) {
                    log.debug("{} returned a session challenge, retrying with its cookies", name);
                    retried(state);
                    continue;
                }
                return response;
            }
            if (response.status() == 404) {
                return response;
            }
            if (rejectedBody && attempt == maxAttempts) {
                log.error("{} kept answering with a check page instead of {}", name, uri);
                return null;
            }
            if ((rejectedBody || policy.getRetryStatus().test(response.status())) && attempt < maxAttempts) {
                long delay = Math.min(policy.getMaxRetryDelayMs(),
                        retryDelayMillis(header(response.headers(), "Retry-After"), attempt));
                log.warn("{} request failed with status {} (attempt {}/{}), retrying in {} ms",
                        name, response.status(), attempt, maxAttempts, delay);
                retried(state);
                pause(state, delay);
                continue;
            }
            return response;
        }
        return null;
    }

    private HttpRequest buildRequest(HostPolicy policy, HostState state, URI uri,
                                     Map<String, String> headers, String postBody) {
        HttpRequest.Builder builder = HttpRequest.newBuilder().uri(uri).timeout(policy.getTimeout());
        Map<String, String> all = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        all.putAll(policy.getHeaders());
        all.putAll(headers);
        all.forEach(builder::header);
        String cookies = cookieHeader(state);
        if (!cookies.isEmpty()) {
            builder.header("Cookie", cookies);
        }
        return postBody == null
                ? builder.GET().build()
                : builder.POST(HttpRequest.BodyPublishers.ofString(postBody)).build();
    }

    /**
     * Parses both forms allowed by RFC 9110: delay-seconds and HTTP-date;
     * without a usable value waits one second per attempt.
     */
    static long retryDelayMillis(String retryAfter, int attempt) {
        long fallback = 1000L * attempt;
        if (retryAfter == null || retryAfter.isBlank()) {
            return fallback;
        }
        try {
            return Math.max(0L, Long.parseLong(retryAfter.trim()) * 1000L);
        } catch (NumberFormatException ignored) {
            // Fall through to the HTTP-date form.
        }
        try {
            ZonedDateTime retryAt = ZonedDateTime.parse(retryAfter.trim(), DateTimeFormatter.RFC_1123_DATE_TIME);
            return Math.max(0L, Duration.between(ZonedDateTime.now(ZoneOffset.UTC), retryAt).toMillis());
        } catch (RuntimeException e) {
            return fallback;
        }
    }

    private static String header(HttpHeaders headers, String name) {
        return headers == null ? null : headers.firstValue(name).orElse(null);
    }

    // --- host slot -------------------------------------------------------

    private static final class HostState {
        final String host;
        final ReentrantLock lock = new ReentrantLock();
        final Condition changed = lock.newCondition();
        boolean busy;
        int interactiveWaiting;
        long nextAllowedAt;
        int connectFailures;
        long unreachableUntil;
        final Map<String, StoredCookie> cookies = new LinkedHashMap<>();
        int requests;
        int retries;
        int tooManyRequests;
        int forbidden;
        long totalMillis;
        long summaryStartedAt;

        HostState(String host, long now) {
            this.host = host;
            this.summaryStartedAt = now;
        }
    }

    private record StoredCookie(String value, long expiresAt) {
    }

    private HostState state(URI uri) {
        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
        return hosts.computeIfAbsent(host, key -> new HostState(key, clock.getAsLong()));
    }

    private boolean acquire(HostState state) {
        boolean background = isBackground();
        state.lock.lock();
        if (!background) {
            state.interactiveWaiting++;
        }
        try {
            while (true) {
                long now = clock.getAsLong();
                boolean yield = background && state.interactiveWaiting > 0;
                if (!state.busy && !yield && now >= state.nextAllowedAt) {
                    state.busy = true;
                    return true;
                }
                if (state.busy || yield) {
                    state.changed.await();
                } else {
                    state.changed.await(state.nextAllowedAt - now, TimeUnit.MILLISECONDS);
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        } finally {
            if (!background) {
                state.interactiveWaiting--;
                state.changed.signalAll();
            }
            state.lock.unlock();
        }
    }

    private void release(HostState state, HostPolicy policy, long started, int status) {
        state.lock.lock();
        try {
            long now = clock.getAsLong();
            long jitter = policy.getJitterMs() > 0 ? ThreadLocalRandom.current().nextLong(policy.getJitterMs() + 1) : 0;
            state.busy = false;
            state.nextAllowedAt = Math.max(state.nextAllowedAt, now + policy.getMinIntervalMs() + jitter);
            state.requests++;
            state.totalMillis += Math.max(0L, now - started);
            if (status == 429) {
                state.tooManyRequests++;
            } else if (status == 403) {
                state.forbidden++;
            }
            if (now - state.summaryStartedAt >= SUMMARY_INTERVAL_MS) {
                log.info("HTTP {} in the last {} min: {} requests, {} retries, {} x 429, {} x 403, average {} ms",
                        state.host, (now - state.summaryStartedAt) / 60_000L, state.requests, state.retries,
                        state.tooManyRequests, state.forbidden, state.totalMillis / state.requests);
                state.requests = 0;
                state.retries = 0;
                state.tooManyRequests = 0;
                state.forbidden = 0;
                state.totalMillis = 0;
                state.summaryStartedAt = now;
            }
            state.changed.signalAll();
        } finally {
            state.lock.unlock();
        }
    }

    private boolean isUnreachable(HostState state) {
        state.lock.lock();
        try {
            return clock.getAsLong() < state.unreachableUntil;
        } finally {
            state.lock.unlock();
        }
    }

    private void connected(HostState state) {
        state.lock.lock();
        try {
            state.connectFailures = 0;
        } finally {
            state.lock.unlock();
        }
    }

    /**
     * Counts a failure to connect (timeout or refusal, not a slow response).
     * True when the host has failed {@link #UNREACHABLE_AFTER_FAILURES} times
     * in a row and is now skipped for {@link #UNREACHABLE_PAUSE_MS}, so a
     * search does not wait for a site that is down.
     */
    private boolean connectionFailed(HostState state, HostPolicy policy, IOException e) {
        if (!(e instanceof HttpConnectTimeoutException) && !(e instanceof ConnectException)) {
            return false;
        }
        state.lock.lock();
        try {
            state.connectFailures++;
            if (state.connectFailures < UNREACHABLE_AFTER_FAILURES) {
                return false;
            }
            state.connectFailures = 0;
            state.unreachableUntil = clock.getAsLong() + UNREACHABLE_PAUSE_MS;
        } finally {
            state.lock.unlock();
        }
        log.warn("{} did not accept {} connections in a row ({}); no requests to {} for {} min",
                policy.getName(), UNREACHABLE_AFTER_FAILURES, e.getClass().getSimpleName(), state.host,
                UNREACHABLE_PAUSE_MS / 60_000L);
        return true;
    }

    private void pause(HostState state, long millis) {
        state.lock.lock();
        try {
            state.nextAllowedAt = Math.max(state.nextAllowedAt, clock.getAsLong() + millis);
        } finally {
            state.lock.unlock();
        }
    }

    private void retried(HostState state) {
        state.lock.lock();
        try {
            state.retries++;
        } finally {
            state.lock.unlock();
        }
    }

    // --- cookies ---------------------------------------------------------

    private String cookieHeader(HostState state) {
        state.lock.lock();
        try {
            long now = clock.getAsLong();
            StringBuilder header = new StringBuilder();
            Iterator<Map.Entry<String, StoredCookie>> entries = state.cookies.entrySet().iterator();
            while (entries.hasNext()) {
                Map.Entry<String, StoredCookie> entry = entries.next();
                if (entry.getValue().expiresAt() <= now) {
                    entries.remove();
                    continue;
                }
                if (!header.isEmpty()) {
                    header.append("; ");
                }
                header.append(entry.getKey()).append('=').append(entry.getValue().value());
            }
            return header.toString();
        } finally {
            state.lock.unlock();
        }
    }

    private void storeCookies(HostState state, HostPolicy policy, HttpHeaders headers) {
        if (headers == null) {
            return;
        }
        List<String> setCookies = headers.allValues("Set-Cookie");
        if (setCookies.isEmpty()) {
            return;
        }
        long now = clock.getAsLong();
        state.lock.lock();
        try {
            for (String header : setCookies) {
                storeCookie(state, policy, header, now);
            }
        } finally {
            state.lock.unlock();
        }
    }

    private static void storeCookie(HostState state, HostPolicy policy, String header, long now) {
        String[] parts = header.split(";");
        int equals = parts[0].indexOf('=');
        if (equals <= 0) {
            return;
        }
        String name = parts[0].substring(0, equals).trim();
        String value = parts[0].substring(equals + 1).trim();
        Long expiresAt = null;
        for (int i = 1; i < parts.length; i++) {
            String attribute = parts[i].trim();
            int separator = attribute.indexOf('=');
            if (separator <= 0) {
                continue;
            }
            String key = attribute.substring(0, separator).trim().toLowerCase(Locale.ROOT);
            String attributeValue = attribute.substring(separator + 1).trim();
            if (key.equals("max-age")) {
                try {
                    expiresAt = now + Long.parseLong(attributeValue) * 1000L;
                } catch (NumberFormatException ignored) {
                    // Keep the default lifetime.
                }
                break;
            }
            if (key.equals("expires")) {
                try {
                    expiresAt = ZonedDateTime.parse(attributeValue, DateTimeFormatter.RFC_1123_DATE_TIME)
                            .toInstant().toEpochMilli();
                } catch (RuntimeException ignored) {
                    // Keep the default lifetime.
                }
            }
        }
        if (expiresAt != null && expiresAt <= now) {
            state.cookies.remove(name);
            return;
        }
        if (!isHeaderSafe(name) || !isHeaderSafe(value)) {
            return;
        }
        state.cookies.put(name, new StoredCookie(value,
                expiresAt != null ? expiresAt : now + policy.getCookieTtl().toMillis()));
    }

    /**
     * Applies the cookies of a challenge page. True when they are new, so the
     * request is worth repeating at once; the same challenge again means the
     * cookies did not help, and the host's cookies are dropped.
     */
    private boolean applyChallenge(HostState state, HostPolicy policy, String body) {
        if (body == null || body.isBlank()) {
            return false;
        }
        Map<String, String> challenge = new LinkedHashMap<>(policy.getChallengeCookies().apply(body));
        challenge.entrySet().removeIf(entry -> !isHeaderSafe(entry.getKey()) || !isHeaderSafe(entry.getValue()));
        if (challenge.isEmpty()) {
            return false;
        }
        long now = clock.getAsLong();
        state.lock.lock();
        try {
            boolean changed = false;
            for (Map.Entry<String, String> entry : challenge.entrySet()) {
                StoredCookie current = state.cookies.get(entry.getKey());
                if (current == null || current.expiresAt() <= now || !current.value().equals(entry.getValue())) {
                    state.cookies.put(entry.getKey(),
                            new StoredCookie(entry.getValue(), now + policy.getCookieTtl().toMillis()));
                    changed = true;
                }
            }
            if (!changed) {
                log.debug("{} repeated its session challenge, dropping its cookies", policy.getName());
                state.cookies.clear();
            }
            return changed;
        } finally {
            state.lock.unlock();
        }
    }

    private static boolean isHeaderSafe(String value) {
        if (value == null || value.isEmpty()) {
            return false;
        }
        for (int i = 0; i < value.length(); i++) {
            char character = value.charAt(i);
            if (character <= 0x20 || character == 0x7f) {
                return false;
            }
        }
        return true;
    }
}
