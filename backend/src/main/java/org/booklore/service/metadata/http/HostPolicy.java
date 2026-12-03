package org.booklore.service.metadata.http;

import lombok.Builder;
import lombok.Getter;

import java.time.Duration;
import java.util.Map;
import java.util.function.Function;
import java.util.function.IntPredicate;
import java.util.function.Predicate;

/**
 * How {@link ScrapingHttpClient} talks to one site: pauses, retries, headers
 * and cookies. Each parser builds its own policy.
 */
@Getter
@Builder(toBuilder = true)
public final class HostPolicy {

    /** How long a search page is kept in {@link ProviderResponseCache}. */
    public static final Duration SEARCH_TTL = Duration.ofHours(24);
    /** How long a book page is kept in {@link ProviderResponseCache}. */
    public static final Duration DETAIL_TTL = Duration.ofDays(7);

    /** Name used in logs ("FB2.top"). */
    private final String name;

    @Builder.Default
    private final Duration timeout = Duration.ofSeconds(15);

    /** Pause between the end of one request and the start of the next to the same host. */
    @Builder.Default
    private final long minIntervalMs = 0L;

    /** Random addition to {@link #minIntervalMs}, from 0 to this value. */
    @Builder.Default
    private final long jitterMs = 0L;

    @Builder.Default
    private final int maxAttempts = 3;

    @Builder.Default
    private final IntPredicate retryStatus = status -> status == 403 || status == 429 || status >= 500;

    /** Upper bound for a Retry-After pause. */
    @Builder.Default
    private final long maxRetryDelayMs = 30_000L;

    /** Sent with every request; headers given to a single call override them. */
    @Builder.Default
    private final Map<String, String> headers = Map.of();

    /** Keep cookies the host sets and send them back. */
    @Builder.Default
    private final boolean cookies = false;

    /** Lifetime of a cookie that has neither Max-Age nor Expires. */
    @Builder.Default
    private final Duration cookieTtl = Duration.ofMinutes(30);

    /** A 2xx body that is not the page yet and should be requested again (Cloudflare check). */
    @Builder.Default
    private final Predicate<String> retryBody = body -> false;

    /**
     * Cookies a non-2xx challenge page sets from its script. The request is
     * repeated with them at once; the same challenge again drops the host's cookies.
     */
    @Builder.Default
    private final Function<String, Map<String, String>> challengeCookies = body -> Map.of();

    /** How long a 2xx page of this URL is cached; null — not cached. */
    @Builder.Default
    private final Function<String, Duration> cacheTtl = url -> null;

    /** A 2xx page that must not be cached (FB2.top "too many requests" page). */
    @Builder.Default
    private final Predicate<String> cacheable = body -> true;

    /** False: only the status and final URI are cached (an ISBN redirect needs no page). */
    @Builder.Default
    private final boolean cacheBody = true;

    /** Book pages for {@link #DETAIL_TTL}, everything else for {@link #SEARCH_TTL}. */
    public static Function<String, Duration> searchOrDetail(Predicate<String> isDetailUrl) {
        return url -> isDetailUrl.test(url) ? DETAIL_TTL : SEARCH_TTL;
    }
}
