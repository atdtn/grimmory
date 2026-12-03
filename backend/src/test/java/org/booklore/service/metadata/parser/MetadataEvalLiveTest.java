package org.booklore.service.metadata.parser;

import org.booklore.model.dto.Book;
import org.booklore.model.dto.BookMetadata;
import org.booklore.model.dto.request.FetchMetadataRequest;
import org.booklore.model.dto.settings.AppSettings;
import org.booklore.model.dto.settings.MetadataProviderSettings;
import org.booklore.service.appsettings.AppSettingService;
import org.booklore.service.metadata.http.ProviderResponseCache;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.InputStream;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Live quality check of the metadata providers against a fixed set of library
 * books ({@code metadata-eval/books.json}) with the expected ID on every site.
 * Runs only by hand: it talks to the real sites.
 *
 * <pre>
 * METADATA_EVAL=true EVAL_OUT=/some/dir ./gradlew test --tests '*MetadataEvalLiveTest*'
 * </pre>
 *
 * <ul>
 *   <li>{@code EVAL_PROVIDERS} — comma list of providers (default: all).</li>
 *   <li>{@code EVAL_PAUSE_MS} — pause between books on one site (default 10000).</li>
 *   <li>{@code EVAL_LIMIT}, {@code EVAL_FW_LIMIT} — number of books (default 40 / 25; Fantasy Worlds
 *       waits 10 s between its own requests).</li>
 *   <li>{@code EVAL_TOP=search|stored} — call {@code fetchTopMetadata} as a refresh does; with
 *       {@code stored} the book carries its expected provider ID.</li>
 *   <li>{@code EVAL_GOODREADS_ISBN=true} — also run {@link #goodreadsIsbn()} over
 *       {@code metadata-eval/goodreads-isbn.json}; {@code EVAL_ISBN_PAUSE_MS} (default 3000).</li>
 * </ul>
 *
 * Expected values in books.json, per provider key: a list of acceptable IDs, {@code "absent"}
 * (the site has no such book) or {@code "unclear"} (not counted). A missing key is "unlabeled".
 * Prints a summary and writes {@code eval-<provider>.tsv} and {@code eval-summary.txt} to EVAL_OUT.
 */
@EnabledIfEnvironmentVariable(named = "METADATA_EVAL", matches = "true")
class MetadataEvalLiveTest {

    private static final ObjectMapper OM = new ObjectMapper();
    private static final List<String> ALL_PROVIDERS =
            List.of("litres", "fb2top", "fantasyworlds", "litnet", "labirint", "goodreads");

    /** One cache shared by all providers, as in the application; only with EVAL_CACHE=true. */
    private static final ProviderResponseCache CACHE =
            Boolean.parseBoolean(System.getenv("EVAL_CACHE")) ? new ProviderResponseCache(true) : null;

    private record Provider(String key, BookParser parser, LoggingHttpClient client, Function<BookMetadata, String> id) {
    }

    @Test
    void searchByTitleAndAuthor() throws Exception {
        JsonNode books = OM.readTree(resource("metadata-eval/books.json"));
        int limit = Integer.parseInt(env("EVAL_LIMIT", "40"));
        int fwLimit = Integer.parseInt(env("EVAL_FW_LIMIT", "25"));
        long pause = Long.parseLong(env("EVAL_PAUSE_MS", "10000"));

        Map<String, String> summary = new TreeMap<>();
        List<Thread> threads = new ArrayList<>();
        for (Provider provider : providers()) {
            Thread thread = new Thread(() -> {
                int count = Math.min(provider.key().equals("fantasyworlds") ? fwLimit : limit, books.size());
                // With EVAL_CACHE the set runs twice; the second pass shows what the cache saves.
                int passes = CACHE == null ? 1 : 2;
                for (int pass = 1; pass <= passes; pass++) {
                String suffix = passes == 1 ? "" : "-pass" + pass;
                int passRequests0 = provider.client().requests.get();
                Map<String, Integer> verdicts = new TreeMap<>();
                StringBuilder tsv = new StringBuilder(
                        "i\ttitle\tauthor\texpected\tverdict\ttop1\ttop2\ttop3\tms\trequests\tnon200\n");
                for (int i = 0; i < count; i++) {
                    JsonNode book = books.get(i);
                    String title = book.path("title").asText();
                    String author = book.path("author").asText();
                    LoggingHttpClient client = provider.client();
                    int requests0 = client.requests.get();
                    int errors0 = client.non200.get();
                    long t0 = System.currentTimeMillis();
                    JsonNode expected0 = book.path("expected").path(provider.key());
                    List<BookMetadata> results;
                    try {
                        FetchMetadataRequest request = FetchMetadataRequest.builder().title(title).author(author).build();
                        String top = env("EVAL_TOP", "");
                        if (top.isEmpty()) {
                            results = provider.parser().fetchMetadata(Book.builder().build(), request);
                        } else {
                            // As a refresh calls it; "stored" also gives the book its expected ID.
                            BookMetadata.BookMetadataBuilder metadata = BookMetadata.builder().title(title)
                                    .authors(List.of(author));
                            if (top.equals("stored") && expected0.isArray() && !expected0.isEmpty()) {
                                storeId(metadata, provider.key(), expected0.get(0).asText());
                            }
                            BookMetadata result = provider.parser().fetchTopMetadata(
                                    Book.builder().metadata(metadata.build()).build(), request);
                            results = result == null ? List.of() : List.of(result);
                        }
                    } catch (Exception e) {
                        client.log("EXCEPTION " + e);
                        results = List.of();
                    }
                    if (results == null) {
                        results = List.of();
                    }
                    JsonNode expected = book.path("expected").path(provider.key());
                    String verdict = verdict(expected, results, provider.id());
                    verdicts.merge(verdict.replaceAll("\\(.*", ""), 1, Integer::sum);
                    List<String> cells = new ArrayList<>(List.of(String.valueOf(i + 1), title, author,
                            expected.isMissingNode() ? "" : expected.toString(), verdict));
                    for (int r = 0; r < 3; r++) {
                        cells.add(r < results.size() ? describe(results.get(r), provider.id()) : "");
                    }
                    cells.add(String.valueOf(System.currentTimeMillis() - t0));
                    cells.add(String.valueOf(client.requests.get() - requests0));
                    cells.add(String.valueOf(client.non200.get() - errors0));
                    tsv.append(String.join("\t", cells)).append('\n');
                    System.out.println(provider.key() + suffix + " " + (i + 1) + "/" + count + " " + title + " -> " + verdict);
                    write("eval-" + provider.key() + suffix + ".tsv", tsv.toString());
                    write("eval-" + provider.key() + ".http.log", client.logText());
                    // A cached book made no requests, so there is nothing to pause for.
                    boolean madeRequests = client.requests.get() > requests0;
                    if (madeRequests && i + 1 < count && !sleep(pause)) {
                        return;
                    }
                }
                synchronized (summary) {
                    summary.put(provider.key() + suffix, verdicts + " requests="
                            + (provider.client().requests.get() - passRequests0)
                            + " non200=" + provider.client().non200.get());
                }
                }
            }, provider.key());
            threads.add(thread);
            thread.start();
        }
        for (Thread thread : threads) {
            thread.join();
        }
        StringBuilder text = new StringBuilder();
        summary.forEach((key, value) -> text.append(key).append(": ").append(value).append('\n'));
        System.out.println(text);
        write("eval-summary.txt", text.toString());
    }

    /**
     * What a metadata refresh gets from Goodreads for a book that has an ISBN:
     * {@code fetchTopMetadata} with ISBN, title and author, as the app sends them.
     * The ISBNs are the ones Goodreads resolved in the application log.
     */
    @Test
    @EnabledIfEnvironmentVariable(named = "EVAL_GOODREADS_ISBN", matches = "true")
    void goodreadsIsbn() throws Exception {
        JsonNode entries = OM.readTree(resource("metadata-eval/goodreads-isbn.json"));
        int limit = Integer.parseInt(env("EVAL_ISBN_LIMIT", String.valueOf(entries.size())));
        long pause = Long.parseLong(env("EVAL_ISBN_PAUSE_MS", "3000"));
        LoggingHttpClient client = new LoggingHttpClient("goodreads-isbn", appHttpClient());
        GoodReadsParser parser = new GoodReadsParser(client, settings(), OM);

        StringBuilder tsv = new StringBuilder("i\tisbn\ttitle\tauthor\tlogGoodreadsId\tresultId\tresultTitle\tresultAuthors\tlanguage\tms\n");
        for (int i = 0; i < Math.min(limit, entries.size()); i++) {
            JsonNode entry = entries.get(i);
            String isbn = entry.path("isbn").asText();
            String title = entry.path("title").asText();
            String author = entry.path("author").isNull() ? null : entry.path("author").asText();
            BookMetadata bookMetadata = BookMetadata.builder().title(title).isbn13(isbn)
                    .authors(author == null ? null : List.of(author)).build();
            long t0 = System.currentTimeMillis();
            BookMetadata result;
            try {
                result = parser.fetchTopMetadata(Book.builder().metadata(bookMetadata).build(),
                        FetchMetadataRequest.builder().isbn(isbn).title(title).author(author).build());
            } catch (Exception e) {
                client.log("EXCEPTION " + e);
                result = null;
            }
            tsv.append(String.join("\t", String.valueOf(i + 1), isbn, title, String.valueOf(author),
                    entry.path("logGoodreadsId").asText(),
                    result == null ? "" : String.valueOf(result.getGoodreadsId()),
                    result == null ? "" : String.valueOf(result.getTitle()),
                    result == null ? "" : String.valueOf(result.getAuthors()),
                    result == null ? "" : String.valueOf(result.getLanguage()),
                    String.valueOf(System.currentTimeMillis() - t0))).append('\n');
            System.out.println("goodreads-isbn " + (i + 1) + " " + title + " -> "
                    + (result == null ? "-" : result.getTitle()));
            write("eval-goodreads-isbn.tsv", tsv.toString());
            write("eval-goodreads-isbn.http.log", client.logText());
            if (!sleep(pause)) {
                return;
            }
        }
    }

    /**
     * For books with a known ID: what {@code fetchDetailedMetadata(id)} returns
     * compared with the search result for the same book, field by field. Shows
     * what a refresh by stored ID would lose. {@code EVAL_STORED_ID=true},
     * {@code EVAL_STORED_ID_LIMIT} books per provider (default 6).
     */
    @Test
    @EnabledIfEnvironmentVariable(named = "EVAL_STORED_ID", matches = "true")
    void detailsByIdAgainstSearchResult() throws Exception {
        JsonNode books = OM.readTree(resource("metadata-eval/books.json"));
        int limit = Integer.parseInt(env("EVAL_STORED_ID_LIMIT", "6"));
        long pause = Long.parseLong(env("EVAL_PAUSE_MS", "10000"));
        StringBuilder report = new StringBuilder();
        List<Thread> threads = new ArrayList<>();
        for (Provider provider : providers()) {
            Thread thread = new Thread(() -> {
                StringBuilder lines = new StringBuilder();
                int done = 0;
                for (int i = 0; i < books.size() && done < limit; i++) {
                    JsonNode book = books.get(i);
                    JsonNode expected = book.path("expected").path(provider.key());
                    if (!expected.isArray()) {
                        continue;
                    }
                    List<BookMetadata> results;
                    try {
                        results = provider.parser().fetchMetadata(Book.builder().build(), FetchMetadataRequest.builder()
                                .title(book.path("title").asText()).author(book.path("author").asText()).build());
                    } catch (Exception e) {
                        results = List.of();
                    }
                    BookMetadata fromSearch = results.isEmpty() ? null : results.getFirst();
                    if (fromSearch == null) {
                        continue;
                    }
                    String id = provider.id().apply(fromSearch);
                    sleep(pause);
                    BookMetadata byId = provider.parser() instanceof DetailedMetadataProvider detailed
                            ? detailed.fetchDetailedMetadata(id) : null;
                    lines.append(provider.key()).append(' ').append(id).append(' ').append(fromSearch.getTitle())
                            .append('\n').append(differences(fromSearch, byId));
                    done++;
                    sleep(pause);
                }
                synchronized (report) {
                    report.append(lines);
                }
            }, provider.key());
            threads.add(thread);
            thread.start();
        }
        for (Thread thread : threads) {
            thread.join();
        }
        System.out.println(report);
        write("eval-stored-id.txt", report.toString());
    }

    /** Fields the search result has that the by-ID result lacks or has differently. */
    static String differences(BookMetadata fromSearch, BookMetadata byId) {
        if (byId == null) {
            return "    by id: null\n";
        }
        StringBuilder out = new StringBuilder();
        for (java.lang.reflect.Method getter : BookMetadata.class.getMethods()) {
            if (!getter.getName().startsWith("get") || getter.getParameterCount() > 0
                    || getter.getName().endsWith("Locked") || getter.getName().equals("getClass")) {
                continue;
            }
            try {
                Object searched = getter.invoke(fromSearch);
                Object loaded = getter.invoke(byId);
                if (searched == null || (searched instanceof java.util.Collection<?> c && c.isEmpty())) {
                    continue;
                }
                if (!java.util.Objects.equals(String.valueOf(searched), String.valueOf(loaded))) {
                    out.append("    ").append(getter.getName().substring(3)).append(": search=")
                            .append(abbreviate(searched)).append(" | byId=").append(abbreviate(loaded)).append('\n');
                }
            } catch (ReflectiveOperationException e) {
                out.append("    ").append(getter.getName()).append(": ").append(e).append('\n');
            }
        }
        return out.length() == 0 ? "    same\n" : out.toString();
    }

    private static String abbreviate(Object value) {
        String text = String.valueOf(value);
        return text.length() > 80 ? text.substring(0, 80) + "…" : text;
    }

    private static void storeId(BookMetadata.BookMetadataBuilder metadata, String provider, String id) {
        switch (provider) {
            case "litres" -> metadata.litresId(id);
            case "fb2top" -> metadata.fb2TopId(id);
            case "fantasyworlds" -> metadata.fantasyWorldsId(id);
            case "litnet" -> metadata.litnetId(id);
            case "labirint" -> metadata.labirintId(id);
            case "goodreads" -> metadata.goodreadsId(id);
            default -> throw new IllegalArgumentException(provider);
        }
    }

    static String verdict(JsonNode expected, List<BookMetadata> results, Function<BookMetadata, String> id) {
        if (expected.isMissingNode() || expected.isNull()) {
            return results.isEmpty() ? "UNLABELED_EMPTY" : "UNLABELED";
        }
        if (expected.isString()) {
            return switch (expected.asText()) {
                case "absent" -> results.isEmpty() ? "ABSENT_OK" : "FALSE_HIT";
                case "unclear" -> "UNCLEAR";
                default -> throw new IllegalArgumentException("Unknown expected value: " + expected);
            };
        }
        Set<String> ids = new HashSet<>();
        expected.forEach(node -> ids.add(node.asText()));
        if (results.isEmpty()) {
            return "MISSED";
        }
        for (int i = 0; i < results.size(); i++) {
            if (ids.contains(id.apply(results.get(i)))) {
                return i == 0 ? "CORRECT" : "WRONG(rank " + (i + 1) + ")";
            }
        }
        return "WRONG";
    }

    private static String describe(BookMetadata metadata, Function<BookMetadata, String> id) {
        return id.apply(metadata) + " | " + metadata.getTitle() + " | " + metadata.getAuthors();
    }

    private static List<Provider> providers() {
        String only = env("EVAL_PROVIDERS", "");
        List<String> keys = only.isBlank() ? ALL_PROVIDERS : Arrays.asList(only.split(","));
        AppSettingService settings = settings();
        List<Provider> providers = new ArrayList<>();
        for (String key : keys) {
            LoggingHttpClient client = new LoggingHttpClient(key, appHttpClient());
            ProviderResponseCache cache = CACHE == null ? ProviderResponseCache.disabled() : CACHE;
            providers.add(switch (key) {
                case "litres" -> new Provider(key, new LitresParser(OM, settings, client, cache), client, BookMetadata::getLitresId);
                case "fb2top" -> new Provider(key, new Fb2TopParser(settings, client, cache), client, BookMetadata::getFb2TopId);
                case "fantasyworlds" -> new Provider(key, new FantasyWorldsParser(OM, settings, client, cache), client,
                        BookMetadata::getFantasyWorldsId);
                case "litnet" -> new Provider(key, new LitnetParser(OM, settings, client, cache), client, BookMetadata::getLitnetId);
                case "labirint" -> new Provider(key, new LabirintParser(settings, client, cache), client, BookMetadata::getLabirintId);
                case "goodreads" -> new Provider(key, new GoodReadsParser(client, settings, OM, cache), client,
                        BookMetadata::getGoodreadsId);
                default -> throw new IllegalArgumentException("Unknown provider: " + key);
            });
        }
        return providers;
    }

    /** Same settings as the application's HttpClient bean ({@code HttpClientConfig}). */
    private static HttpClient appHttpClient() {
        return HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_2)
                .connectTimeout(Duration.ofSeconds(10))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
    }

    private static AppSettingService settings() {
        AppSettingService service = mock(AppSettingService.class);
        MetadataProviderSettings providers = new MetadataProviderSettings();
        var litres = new MetadataProviderSettings.Litres();
        litres.setEnabled(true);
        providers.setLitres(litres);
        var litnet = new MetadataProviderSettings.Litnet();
        litnet.setEnabled(true);
        providers.setLitnet(litnet);
        var labirint = new MetadataProviderSettings.Labirint();
        labirint.setEnabled(true);
        providers.setLabirint(labirint);
        var fb2Top = new MetadataProviderSettings.Fb2Top();
        fb2Top.setEnabled(true);
        providers.setFb2Top(fb2Top);
        var fantasyWorlds = new MetadataProviderSettings.FantasyWorlds();
        fantasyWorlds.setEnabled(true);
        providers.setFantasyWorlds(fantasyWorlds);
        var goodreads = new MetadataProviderSettings.Goodreads();
        goodreads.setEnabled(true);
        providers.setGoodReads(goodreads);
        AppSettings appSettings = new AppSettings();
        appSettings.setMetadataProviderSettings(providers);
        when(service.getAppSettings()).thenReturn(appSettings);
        return service;
    }

    private static String resource(String path) throws IOException {
        try (InputStream in = MetadataEvalLiveTest.class.getClassLoader().getResourceAsStream(path)) {
            if (in == null) {
                throw new IOException("Missing test resource " + path);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static String env(String name, String fallback) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? fallback : value;
    }

    private static boolean sleep(long ms) {
        try {
            Thread.sleep(ms);
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private static void write(String name, String content) {
        String dir = System.getenv("EVAL_OUT");
        if (dir == null || dir.isBlank()) {
            return;
        }
        try {
            Files.writeString(Path.of(dir, name), content);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Delegating client that logs every request with its status. */
    static final class LoggingHttpClient extends HttpClient {
        private final HttpClient delegate;
        private final StringBuffer log = new StringBuffer();
        private final long start = System.currentTimeMillis();
        final AtomicInteger requests = new AtomicInteger();
        final AtomicInteger non200 = new AtomicInteger();

        LoggingHttpClient(String name, HttpClient delegate) {
            this.delegate = delegate;
            log("start " + name);
        }

        void log(String line) {
            log.append(String.format("%7.1fs %s%n", (System.currentTimeMillis() - start) / 1000.0, line));
        }

        String logText() {
            return log.toString();
        }

        @Override
        public <T> HttpResponse<T> send(HttpRequest request, HttpResponse.BodyHandler<T> handler)
                throws IOException, InterruptedException {
            requests.incrementAndGet();
            try {
                HttpResponse<T> response = delegate.send(request, handler);
                if (response.statusCode() != 200) {
                    non200.incrementAndGet();
                }
                log(response.statusCode() + " " + request.method() + " " + request.uri()
                        + (response.uri().equals(request.uri()) ? "" : " -> " + response.uri()));
                return response;
            } catch (IOException e) {
                non200.incrementAndGet();
                log("IOEXCEPTION " + request.uri() + " " + e);
                throw e;
            }
        }

        @Override
        public <T> CompletableFuture<HttpResponse<T>> sendAsync(HttpRequest request, HttpResponse.BodyHandler<T> handler) {
            requests.incrementAndGet();
            log("ASYNC " + request.uri());
            return delegate.sendAsync(request, handler);
        }

        @Override
        public <T> CompletableFuture<HttpResponse<T>> sendAsync(HttpRequest request, HttpResponse.BodyHandler<T> handler,
                                                                HttpResponse.PushPromiseHandler<T> pushPromiseHandler) {
            requests.incrementAndGet();
            log("ASYNC " + request.uri());
            return delegate.sendAsync(request, handler, pushPromiseHandler);
        }

        @Override public Optional<java.net.CookieHandler> cookieHandler() { return delegate.cookieHandler(); }
        @Override public Optional<Duration> connectTimeout() { return delegate.connectTimeout(); }
        @Override public Redirect followRedirects() { return delegate.followRedirects(); }
        @Override public Optional<java.net.ProxySelector> proxy() { return delegate.proxy(); }
        @Override public javax.net.ssl.SSLContext sslContext() { return delegate.sslContext(); }
        @Override public javax.net.ssl.SSLParameters sslParameters() { return delegate.sslParameters(); }
        @Override public Optional<java.net.Authenticator> authenticator() { return delegate.authenticator(); }
        @Override public Version version() { return delegate.version(); }
        @Override public Optional<Executor> executor() { return delegate.executor(); }
    }
}
