package org.booklore.service.metadata.http;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Expiry;
import com.github.benmanes.caffeine.cache.Ticker;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpHeaders;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * Pages the metadata providers returned, shared by all of them: a repeated
 * search or refresh of the same book does not go to the site again. Search
 * pages are kept {@link HostPolicy#SEARCH_TTL}, book pages
 * {@link HostPolicy#DETAIL_TTL}, at most {@link #MAX_BYTES} in all. Pages are
 * kept gzip-compressed: a Labirint page is 0.4–0.8 MB of text, about 1.5 MB
 * in memory as a Cyrillic Java string, and compresses about tenfold.
 * Turned off with {@code app.metadata-cache.enabled=false}
 * ({@code METADATA_CACHE_ENABLED=false}).
 */
@Slf4j
@Component
public class ProviderResponseCache {

    static final long MAX_BYTES = 50L * 1024 * 1024;

    private record Entry(int status, byte[] body, URI uri, Duration ttl) {
    }

    private static final ProviderResponseCache DISABLED = new ProviderResponseCache(false, MAX_BYTES, Ticker.systemTicker());

    private final Cache<String, Entry> cache;

    @Autowired
    public ProviderResponseCache(@Value("${app.metadata-cache.enabled:true}") boolean enabled) {
        this(enabled, MAX_BYTES, Ticker.systemTicker());
        log.info("Metadata provider response cache {}", enabled ? "enabled, up to 50 MB" : "disabled");
    }

    ProviderResponseCache(boolean enabled, long maxBytes, Ticker ticker) {
        this.cache = !enabled ? null : Caffeine.newBuilder()
                .maximumWeight(maxBytes)
                .weigher((String key, Entry entry) -> weight(key, entry))
                .expireAfter(Expiry.creating((String key, Entry entry) -> entry.ttl()))
                .ticker(ticker)
                .build();
    }

    /** A cache that keeps nothing (tests, parsers built outside Spring). */
    public static ProviderResponseCache disabled() {
        return DISABLED;
    }

    ScrapingHttpClient.Response get(String key) {
        if (cache == null) {
            return null;
        }
        Entry entry = cache.getIfPresent(key);
        if (entry == null) {
            return null;
        }
        return new ScrapingHttpClient.Response(entry.status(), entry.body() == null ? null : gunzip(entry.body()),
                entry.uri(), HttpHeaders.of(Map.of(), (name, value) -> true));
    }

    void put(String key, ScrapingHttpClient.Response response, Duration ttl, boolean keepBody) {
        if (cache != null && ttl != null && ttl.isPositive()) {
            byte[] body = keepBody && response.body() != null ? gzip(response.body()) : null;
            cache.put(key, new Entry(response.status(), body, response.uri(), ttl));
        }
    }

    void cleanUp() {
        if (cache != null) {
            cache.cleanUp();
        }
    }

    long size() {
        return cache == null ? 0 : cache.estimatedSize();
    }

    private static int weight(String key, Entry entry) {
        long bytes = key.length() * 2L + (entry.body() == null ? 0 : entry.body().length);
        return (int) Math.min(Integer.MAX_VALUE, bytes);
    }

    private static byte[] gzip(String text) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (GZIPOutputStream out = new GZIPOutputStream(bytes)) {
            out.write(text.getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return bytes.toByteArray();
    }

    private static String gunzip(byte[] data) {
        try (GZIPInputStream in = new GZIPInputStream(new ByteArrayInputStream(data))) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
