package org.booklore.service.metadata.parser;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import org.springframework.web.util.UriComponentsBuilder;
import org.booklore.model.dto.settings.MetadataProviderSettings;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import org.booklore.model.dto.Book;
import org.booklore.model.dto.BookMetadata;
import org.booklore.model.dto.BookReview;
import org.booklore.model.dto.request.FetchMetadataRequest;
import org.booklore.model.enums.MetadataProvider;
import org.booklore.service.appsettings.AppSettingService;
import org.booklore.service.metadata.match.MatchLog;
import org.booklore.util.BookUtils;
import org.booklore.util.LanguageNormalizer;
import lombok.AllArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jsoup.Jsoup;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import tools.jackson.core.type.TypeReference;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;
import java.util.function.Function;
import java.util.regex.Pattern;

@Slf4j
@Service
@AllArgsConstructor
public class GoodReadsParser implements BookParser, DetailedMetadataProvider {
    private static final TypeReference<List<GoodreadsAutocompleteEntry>> AUTOCOMPLETE_RESPONSE_TYPE = new TypeReference<>() {};

    private static final String USER_AGENT = "Mozilla/5.0 (X11; Linux x86_64; rv:154.0) Gecko/20100101 Firefox/154.0";
    private static final String EXTERNAL_URL_TEMPLATE = "https://www.goodreads.com/book/show/{id}";
    private static final String GRAPHQL_ENDPOINT = "https://kxbwmqov6jgg3daaamb744ycu4.appsync-api.us-east-1.amazonaws.com/graphql";
    private static final String API_KEY = "da2-qadjawzt4vafhfci5we3sf65pe";
    /** What is read for one book; see {@link #buildBooksQuery}. */
    private static final String BOOK_FIELDS = """
                    title
                    description
                    imageUrl
                    primaryContributorEdge { node { name } }
                    secondaryContributorEdges { node { name } }
                    bookSeries { userPosition series { title } }
                    bookGenres { genre { name } }
                    details {
                        numPages
                        publicationTime
                        publisher
                        isbn
                        isbn13
                        language { name }
                    }
                    work {
                        stats { averageRating ratingsCount }
                        reviews {
                            edges {
                                node {
                                    text
                                    rating
                                    spoilerStatus
                                    updatedAt
                                    creator {
                                        name
                                        followersCount
                                        textReviewsCount
                                    }
                                }
                            }
                        }
                    }
                    """;
    private static final String BASE_AUTOCOMPLETE_URL = "https://www.goodreads.com/book/auto_complete?format=json&q=";
    private static final String BASE_ISBN_URL = "https://www.goodreads.com/book/isbn/";
    /**
     * "/book/show/105180940-nasledie-zvezdnogo-drakona-otbor", "/book/show/41817486.A_Clockwork_Orange"
     * and "/book/show/20341995": the ISBN redirect often has no slug, and the
     * slug must not take the last digit of the ID.
     */
    private static final Pattern PATTERN_PATH_GOODREADS_ID = Pattern.compile("^/book/show/([0-9]+)(?:[-.][^/]*)?$");
    private static final Pattern CYRILLIC = Pattern.compile("\\p{IsCyrillic}");
    private static final int COUNT_DETAILED_METADATA_TO_GET = 3;

    private final HttpClient httpClient;
    private final AppSettingService appSettingService;
    private final ObjectMapper objectMapper;

    private record TitleInfo(String title, String subtitle) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record GoodreadsAutocompleteEntry(String bookId, String workId, String title,
                                              GoodreadsAutocompleteAuthor author, Integer ratingsCount) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record GoodreadsAutocompleteAuthor(String name) {}

    /** Goodreads refused the details request; asking again at once is refused as well. */
    private static final class RequestLimitException extends RuntimeException {
        RequestLimitException(String message) {
            super(message, null, false, false);
        }
    }

    private Optional<MetadataProviderSettings.Goodreads> getSettings() {
        var appSettings = appSettingService.getAppSettings();

        if (
                appSettings == null ||
                appSettings.getMetadataProviderSettings() == null
        ) {
            return Optional.empty();
        }

        return Optional.ofNullable(appSettings.getMetadataProviderSettings().getGoodReads());
    }

    @Override
    public boolean isEnabled() {
        return getSettings()
                .map(MetadataProviderSettings.Goodreads::isEnabled)
                .orElse(false);
    }

    @Override
    public BookMetadata fetchTopMetadata(Book book, FetchMetadataRequest fetchMetadataRequest) {
        String existingGoodreadsId = getExistingGoodreadsId(book);
        if (existingGoodreadsId != null) {
            log.info("GoodReads: Using existing Goodreads ID: {}", existingGoodreadsId);
            try {
                BookMetadata metadata = fetchAndParseBook(existingGoodreadsId);
                if (metadata != null) {
                    return metadata;
                }
                log.warn("GoodReads: Failed to parse details for existing ID: {}, falling back to search", existingGoodreadsId);
            } catch (RequestLimitException e) {
                log.warn("GoodReads: {}", e.getMessage());
                return null;
            } catch (Exception e) {
                log.warn("GoodReads: Error fetching existing ID {}: {}, falling back to search", existingGoodreadsId, e.getMessage());
            }
        }

        return fetchMetadataStream(book, fetchMetadataRequest).blockFirst();
    }

    private String getExistingGoodreadsId(Book book) {
        if (book == null || book.getMetadata() == null) {
            return null;
        }
        String goodreadsId = book.getMetadata().getGoodreadsId();
        if (goodreadsId == null || goodreadsId.isBlank()) {
            return null;
        }
        String numericId = goodreadsId.split("-")[0].split("\\.")[0];
        try {
            Long.parseLong(numericId);
            return goodreadsId;
        } catch (NumberFormatException e) {
            log.debug("GoodReads: Invalid Goodreads ID format: {}", goodreadsId);
            return null;
        }
    }

    @Override
    public List<BookMetadata> fetchMetadata(Book book, FetchMetadataRequest fetchMetadataRequest) {
        return fetchMetadataStream(book, fetchMetadataRequest).collectList().block();
    }

    /**
     * Finds the candidates first and then reads them all with one details
     * request: Goodreads refuses details after about six requests in five
     * minutes, so a request per candidate used up the limit in two searches.
     */
    @Override
    public Flux<BookMetadata> fetchMetadataStream(Book book, FetchMetadataRequest fetchMetadataRequest) {
        return Flux.create(sink -> {
            try {
                for (BookMetadata metadata : findBooks(book, fetchMetadataRequest)) {
                    sink.next(metadata);
                }
                sink.complete();
            } catch (RequestLimitException e) {
                log.warn("GoodReads: {}", e.getMessage());
                sink.complete();
            } catch (Exception e) {
                sink.error(e);
            }
        });
    }

    private List<BookMetadata> findBooks(Book book, FetchMetadataRequest request) throws InterruptedException {
        boolean hasTitle = GoodreadsCandidateSelector.hasTitle(request);
        String isbn = ParserUtils.cleanIsbn(request.getIsbn());
        String isbnId = findIdByIsbn(isbn);

        Set<String> ids = new LinkedHashSet<>();
        if (isbnId != null) {
            ids.add(isbnId);
        }
        if (hasTitle) {
            ids.addAll(selectTitleCandidates(request, Set.copyOf(ids)));
        } else {
            fetchSearchResults(book, request).stream().limit(COUNT_DETAILED_METADATA_TO_GET).forEach(ids::add);
        }

        List<BookMetadata> accepted = new ArrayList<>();
        fetchAndParseBooks(ids).forEach((id, metadata) -> {
            boolean matches;
            if (id.equals(isbnId)) {
                matches = GoodreadsCandidateSelector.acceptIsbnResult(request, isbn, metadata);
            } else if (hasTitle) {
                matches = GoodreadsCandidateSelector.acceptHydrated(request, metadata);
            } else {
                matches = true;
            }
            if (matches) {
                if (hasTitle) {
                    GoodreadsCandidateSelector.restoreFullTitle(request, metadata);
                }
                accepted.add(metadata);
            }
        });
        if (hasTitle && isCyrillic(request.getTitle())) {
            // For some Russian ISBNs Goodreads only has an edition with a
            // romanized title ("Garpiya v Akademii"). A refresh takes the first result.
            accepted.sort(Comparator.comparing(metadata -> !isCyrillic(metadata.getTitle())));
        }
        MatchLog.results(log, "GoodReads", request, accepted);
        return accepted;
    }

    private static boolean isCyrillic(String text) {
        return text != null && CYRILLIC.matcher(text).find();
    }

    /** The Goodreads ID for an ISBN, or null when there is none. */
    private String findIdByIsbn(String isbn) {
        if (isbn == null || isbn.isBlank()) {
            return null;
        }
        if (!MetadataSearchUtils.isValidIsbn(isbn)) {
            log.info("GoodReads: ignoring ISBN {} with a wrong check digit", isbn);
            return null;
        }
        try {
            String id = resolveIsbn(isbn);
            if (id == null) {
                log.info("GoodReads: ISBN {} not found", isbn);
            }
            return id;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } catch (Exception e) {
            log.warn("GoodReads: ISBN lookup failed: {}, falling back to title search", e.getMessage());
            return null;
        }
    }

    /**
     * IDs of the search entries that look like the requested book. The search
     * answer has title and author, so others are dropped without a details request.
     */
    private List<String> selectTitleCandidates(FetchMetadataRequest request, Set<String> exclude)
            throws InterruptedException {
        for (String query : GoodreadsCandidateSelector.searchQueries(request.getTitle(), request.getAuthor())) {
            List<GoodreadsCandidateSelector.Candidate> candidates = search(query).stream()
                    .map(entry -> new GoodreadsCandidateSelector.Candidate(entry.bookId(), entry.workId(), entry.title(),
                            entry.author() == null ? null : entry.author().name(), entry.ratingsCount()))
                    .toList();
            List<String> ids = GoodreadsCandidateSelector.pick(request, candidates, exclude, COUNT_DETAILED_METADATA_TO_GET);
            if (!ids.isEmpty() || candidates.stream().anyMatch(candidate -> exclude.contains(candidate.bookId()))) {
                return ids;
            }
        }
        return List.of();
    }

    private BookMetadata fetchAndParseBook(String goodreadsId) {
        return fetchAndParseBooks(List.of(goodreadsId)).get(goodreadsId);
    }

    /** The books that were found, by ID, in the order of {@code goodreadsIds}. */
    private Map<String, BookMetadata> fetchAndParseBooks(Collection<String> goodreadsIds) {
        Map<String, BookMetadata> books = new LinkedHashMap<>();
        fetchBooksFromGraphql(goodreadsIds).forEach((id, node) -> {
            BookMetadata metadata = parseBookDetails(node, id);
            if (metadata != null) {
                books.put(id, metadata);
            }
        });
        return books;
    }

    private String resolveIsbn(String isbn) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(BASE_ISBN_URL + isbn))
                .header("user-agent", USER_AGENT)
                .GET()
                .build();
        HttpResponse<Void> response = httpClient.send(request, HttpResponse.BodyHandlers.discarding());
        String path = response.uri().getPath();
        var goodreadsIdMatcher = PATTERN_PATH_GOODREADS_ID.matcher(path);
        if (!goodreadsIdMatcher.matches()) {
            return null;
        }
        String id = goodreadsIdMatcher.group(1);
        log.info("GoodReads: ISBN {} resolved to legacyId {}", isbn, id);
        return id;
    }

    /** One query for {@code count} books, aliased {@code book0}, {@code book1}, … */
    private static String buildBooksQuery(int count) {
        StringBuilder variables = new StringBuilder();
        StringBuilder books = new StringBuilder();
        for (int i = 0; i < count; i++) {
            variables.append(i == 0 ? "" : ", ").append("$id").append(i).append(": Int!");
            books.append("book").append(i).append(": getBookByLegacyId(legacyId: $id").append(i).append(") {\n")
                    .append(BOOK_FIELDS).append("}\n");
        }
        return "query getBookPageData(" + variables + ") {\n" + books + "}";
    }

    private Map<String, JsonNode> fetchBooksFromGraphql(Collection<String> goodreadsIds) {
        ObjectNode variables = objectMapper.createObjectNode();
        List<String> ids = new ArrayList<>();
        for (String goodreadsId : goodreadsIds) {
            try {
                variables.put("id" + ids.size(), Integer.parseInt(goodreadsId));
                ids.add(goodreadsId);
            } catch (NumberFormatException e) {
                log.error("Invalid Goodreads ID format: {}", goodreadsId);
            }
        }
        if (ids.isEmpty()) {
            return Map.of();
        }
        log.info("GoodReads: Fetching metadata for Goodreads IDs {} in one request", ids);

        try {
            ObjectNode payload = objectMapper.createObjectNode().put("operationName", "getBookPageData");
            payload.set("variables", variables);
            payload.put("query", buildBooksQuery(ids.size()));

            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(GRAPHQL_ENDPOINT))
                    .header("x-api-key", API_KEY)
                    .header("Content-Type", "application/json")
                    .header("user-agent", USER_AGENT)
                    .POST(HttpRequest.BodyPublishers.ofString(payload.toString()))
                    .build();

            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() < 200 || response.statusCode() > 399) {
                String errorBody = response.body();
                log.error("GraphQL request failed with status: {}, body: {}", response.statusCode(),
                        errorBody != null ? errorBody.substring(0, Math.min(errorBody.length(), 500)) : "null");
                return Map.of();
            }

            JsonNode root = objectMapper.readTree(response.body());
            logGraphqlErrors(root.path("errors"), ids);

            Map<String, JsonNode> books = new LinkedHashMap<>();
            for (int i = 0; i < ids.size(); i++) {
                JsonNode bookNode = root.path("data").path("book" + i);
                if (!bookNode.isMissingNode() && !bookNode.isNull()) {
                    books.put(ids.get(i), bookNode);
                }
            }
            return books;
        } catch (RequestLimitException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Map.of();
        } catch (Exception e) {
            log.error("GraphQL request failed for IDs: {}", ids, e);
            return Map.of();
        }
    }

    /** A missing book is only noted; the other books of the request are still returned. */
    private void logGraphqlErrors(JsonNode errors, List<String> ids) {
        for (JsonNode error : errors) {
            String type = error.path("errorType").asString("");
            if (type.startsWith("WAF")) {
                throw new RequestLimitException("request limit reached (" + type + "), no details for IDs " + ids
                        + ". Goodreads allows about six requests in five minutes");
            }
            if (type.equals("RESOURCE_NOT_FOUND")) {
                log.info("GoodReads: {} of the IDs {} does not exist", error.path("path"), ids);
            } else {
                log.error("GraphQL returned errors: {}", error);
            }
        }
    }

    private BookMetadata parseBookDetails(JsonNode bookNode, String goodreadsId) {
        if (bookNode == null || bookNode.isMissingNode() || bookNode.isNull()) {
            return null;
        }

        String externalUrl = UriComponentsBuilder.fromUriString(EXTERNAL_URL_TEMPLATE)
                .build(goodreadsId)
                .toString();

        BookMetadata.BookMetadataBuilder builder = BookMetadata.builder()
                .goodreadsId(goodreadsId)
                .externalUrl(externalUrl)
                .provider(MetadataProvider.GoodReads);

        try {
            extractContributorDetails(bookNode, builder);
            extractSeriesDetails(bookNode, builder);
            extractBookDetails(bookNode, builder);
            extractWorkDetails(bookNode, builder);

            var reviewSettings = appSettingService.getAppSettings().getMetadataPublicReviewsSettings();
            if (reviewSettings != null && reviewSettings.getProviders() != null) {
                reviewSettings.getProviders().stream()
                        .filter(cfg -> cfg.getProvider() == MetadataProvider.GoodReads && cfg.isEnabled())
                        .findFirst()
                        .ifPresent(cfg -> extractReviews(bookNode, builder, cfg.getMaxReviews()));
            }

        } catch (Exception e) {
            log.error("Error parsing book details for providerBookId: {}", goodreadsId, e);
            return null;
        }

        return builder.build();
    }

    private void extractContributorDetails(JsonNode bookNode, BookMetadata.BookMetadataBuilder builder) {
        List<String> authors = new ArrayList<>();

        JsonNode primaryEdge = bookNode.get("primaryContributorEdge");
        if (primaryEdge != null && primaryEdge.isObject()) {
            JsonNode node = primaryEdge.get("node");
            if (node != null) {
                String name = node.path("name").asText(null);
                if (name != null) {
                    authors.add(name);
                }
            }
        }

        JsonNode secondaryEdges = bookNode.get("secondaryContributorEdges");
        if (secondaryEdges != null && secondaryEdges.isArray()) {
            for (int i = 0; i < secondaryEdges.size(); i++) {
                JsonNode node = secondaryEdges.get(i).path("node");
                String name = node.path("name").asText(null);
                if (name != null) {
                    authors.add(name);
                }
            }
        }

        if (!authors.isEmpty()) {
            builder.authors(authors);
        }
    }

    private void extractReviews(JsonNode bookNode, BookMetadata.BookMetadataBuilder builder, int maxReviews) {
        List<BookReview> reviews = new ArrayList<>();

        JsonNode work = bookNode.get("work");
        if (work == null || !work.isObject()) {
            return;
        }

        JsonNode reviewsJson = work.get("reviews");
        if (reviewsJson == null || !reviewsJson.isObject()) {
            reviewsJson = work.get("reviewStats");
            if (reviewsJson == null) {
                return;
            }
        }

        JsonNode edges = reviewsJson.get("edges");
        if (edges == null || !edges.isArray()) {
            return;
        }

        int count = 0;
        for (int i = 0; i < edges.size() && count < maxReviews; i++) {
            JsonNode reviewNode = edges.get(i).path("node");
            if (reviewNode == null || reviewNode.isMissingNode()) {
                continue;
            }

            try {
                String rawBody = reviewNode.path("text").asText(null);
                String plainBody = rawBody != null ? Jsoup.parse(rawBody).text() : null;
                if (plainBody == null || plainBody.trim().isEmpty()) {
                    continue;
                }

                JsonNode creator = reviewNode.get("creator");
                String reviewerName = creator != null ? creator.path("name").asText(null) : null;
                Integer followersCount = null;
                Integer textReviewsCount = null;
                if (creator != null) {
                    JsonNode fn = creator.path("followersCount");
                    if (fn.canConvertToInt()) {
                        followersCount = fn.asInt();
                    }
                    JsonNode trn = creator.path("textReviewsCount");
                    if (trn.canConvertToInt()) {
                        textReviewsCount = trn.asInt();
                    }
                }

                JsonNode updatedAtNode = reviewNode.path("updatedAt");
                BookReview review = BookReview.builder()
                        .metadataProvider(MetadataProvider.GoodReads)
                        .date(updatedAtNode.isIntegralNumber() ? Instant.ofEpochMilli(updatedAtNode.asLong()) : null)
                        .body(plainBody.trim())
                        .rating(Float.valueOf(reviewNode.path("rating").asText("0")))
                        .spoiler(reviewNode.path("spoilerStatus").asBoolean(false))
                        .reviewerName(reviewerName != null ? reviewerName.trim() : null)
                        .followersCount(followersCount)
                        .textReviewsCount(textReviewsCount)
                        .build();
                reviews.add(review);
                count++;
            } catch (Exception e) {
                log.error("Error parsing review at index {}: {}", i, e.getMessage());
            }
        }

        builder.bookReviews(reviews);
    }

    private void extractSeriesDetails(JsonNode bookNode, BookMetadata.BookMetadataBuilder builder) {
        JsonNode bookSeries = bookNode.get("bookSeries");
        if (bookSeries != null && bookSeries.isArray() && bookSeries.size() > 0) {
            JsonNode first = bookSeries.get(0);
            JsonNode series = first.path("series");
            String seriesName = series.path("title").asText(null);
            if (seriesName != null) {
                builder.seriesName(seriesName);
            }
            builder.seriesNumber(parseNumber(first.path("userPosition").asText(null), Float::parseFloat));
        }
    }

    private void extractBookDetails(JsonNode bookNode, BookMetadata.BookMetadataBuilder builder) {
        TitleInfo titleInfo = parseTitleInfo(bookNode.path("title").asText(null));
        builder.title(titleInfo.title())
                .subtitle(titleInfo.subtitle())
                .description(normalizeNull(bookNode.path("description").asText(null)))
                .thumbnailUrl(normalizeNull(bookNode.path("imageUrl").asText(null)))
                .categories(extractGenres(bookNode));

        JsonNode detailsJson = bookNode.get("details");
        if (detailsJson != null && detailsJson.isObject()) {
            builder.pageCount(parseNumber(detailsJson.path("numPages").asText(null), Integer::parseInt))
                    .publishedDate(convertToLocalDate(detailsJson.path("publicationTime")))
                    .publisher(normalizeNull(detailsJson.path("publisher").asText(null)))
                    .isbn10(normalizeNull(detailsJson.path("isbn").asText(null)))
                    .isbn13(normalizeNull(detailsJson.path("isbn13").asText(null)));

            JsonNode languageJson = detailsJson.get("language");
            if (languageJson != null && languageJson.isObject()) {
                builder.language(LanguageNormalizer.normalize(normalizeNull(languageJson.path("name").asText(null))));
            }
        }
    }

    private void extractWorkDetails(JsonNode bookNode, BookMetadata.BookMetadataBuilder builder) {
        JsonNode work = bookNode.get("work");
        if (work == null || !work.isObject()) {
return;
        }

        JsonNode statsJson = work.get("stats");
        if (statsJson != null && statsJson.isObject()) {
            builder.goodreadsRating(parseNumber(statsJson.path("averageRating").asText(null), Double::parseDouble))
                    .goodreadsReviewCount(parseNumber(statsJson.path("ratingsCount").asText(null), Integer::parseInt));
        }
    }

    private Set<String> extractGenres(JsonNode bookNode) {
        try {
            Set<String> genres = new HashSet<>();
            JsonNode bookGenresArray = bookNode.get("bookGenres");
            if (bookGenresArray != null && bookGenresArray.isArray()) {
                for (int i = 0; i < bookGenresArray.size(); i++) {
                    JsonNode genreJson = bookGenresArray.get(i).path("genre");
                    genres.add(genreJson.path("name").asText());
                }
            }
            return genres;
        } catch (Exception e) {
            log.error("Error extracting genres", e);
            return null;
        }
    }

    private TitleInfo parseTitleInfo(String fullTitle) {
        if (fullTitle == null || "null".equals(fullTitle)) {
            return new TitleInfo(null, null);
        }
        String[] parts = fullTitle.split(":", 2);
        String title = parts[0].trim();
        String subtitle = parts.length > 1 ? parts[1].trim() : null;
        return new TitleInfo(title.isEmpty() ? null : title, subtitle);
    }

    private <T extends Number> T parseNumber(String value, Function<String, T> parser) {
        if (value == null || value.isEmpty() || "null".equals(value)) {
            return null;
        }
        try {
            return parser.apply(value);
        } catch (NumberFormatException e) {
            log.warn("Error parsing number: {}", value);
            return null;
        }
    }

    private String normalizeNull(String s) {
        return "null".equals(s) || (s != null && s.isEmpty()) ? null : s;
    }

    private LocalDate convertToLocalDate(JsonNode publicationTimeNode) {
        if (publicationTimeNode == null || publicationTimeNode.isMissingNode() || publicationTimeNode.isNull()) {
            return null;
        }
        try {
            long millis;
            if (publicationTimeNode.isNumber()) {
                millis = publicationTimeNode.asLong();
            } else {
                String text = publicationTimeNode.asText(null);
                if (text == null || text.isBlank() || "null".equals(text)) {
                    return null;
                }
                millis = Long.parseLong(text);
            }
            return Instant.ofEpochMilli(millis)
                    .atZone(ZoneId.systemDefault())
                    .toLocalDate();
        } catch (Exception e) {
            log.error("Invalid publication time: {}, Error: {}", publicationTimeNode, e.getMessage());
            return null;
        }
    }

    public String generateSearchUrl(String searchTerm) {
        String encodedSearchTerm = URLEncoder.encode(searchTerm, StandardCharsets.UTF_8);
        String url = BASE_AUTOCOMPLETE_URL + encodedSearchTerm;
        log.info("Goodreads Query URL: {}", url);
        return url;
    }

    public List<String> fetchSearchResults(Book book, FetchMetadataRequest request) throws InterruptedException {
        String searchTerm = getSearchTerm(book, request);

        if (searchTerm == null || searchTerm.isEmpty()) {
            log.info("GoodReads: No metadata previews found (no ISBN, title, or filename).");
            return Collections.emptyList();
        }

        return search(searchTerm).stream()
                .map(GoodreadsAutocompleteEntry::bookId)
                .filter(Objects::nonNull)
                .filter(id -> !id.isBlank())
                .toList();
    }

    private List<GoodreadsAutocompleteEntry> search(String searchTerm) throws InterruptedException {
        try {
            List<GoodreadsAutocompleteEntry> records = fetchJson(generateSearchUrl(searchTerm), AUTOCOMPLETE_RESPONSE_TYPE);
            Thread.sleep(Duration.ofSeconds(1));
            return records == null ? List.of() : records.stream().filter(Objects::nonNull).toList();

        } catch (InterruptedException e) {
            throw e;
        } catch (Exception e) {
            log.error("Error fetching metadata previews: {}", e.getMessage());
            return Collections.emptyList();
        }
    }

    private String getSearchTerm(Book book, FetchMetadataRequest request) {
        if (request.getTitle() != null && !request.getTitle().isEmpty()) {
            // We used to include the author name, but with the new autocomplete
            // endpoint it leads to less reliable results.
            return request.getTitle();
        }
        return (book.getPrimaryFile() != null && book.getPrimaryFile().getFileName() != null && !book.getPrimaryFile().getFileName().isEmpty()
                ? BookUtils.cleanFileName(book.getPrimaryFile().getFileName())
                : null);
    }

    @Override
    public BookMetadata fetchDetailedMetadata(String goodreadsId) {
        log.info("GoodReads: Fetching detailed metadata for ID: {}", goodreadsId);
        try {
            return fetchAndParseBook(goodreadsId);
        } catch (RequestLimitException e) {
            log.warn("GoodReads: {}", e.getMessage());
            return null;
        } catch (Exception e) {
            log.error("Error fetching detailed metadata for GoodReads ID: {}", goodreadsId, e);
            return null;
        }
    }

    private <T> T fetchJson(String url, TypeReference<T> typeReference) throws InterruptedException {
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .header("user-agent", USER_AGENT)
                .GET()
                .build();

        try {
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());

            if (response.statusCode() < 200 || response.statusCode() > 399) {
                log.error("GoodReads request failed with status code: {}", response.statusCode());
                throw new RuntimeException("Failed to query GoodReads");
            }

            return objectMapper.readValue(response.body(), typeReference);
        } catch (InterruptedException e) {
            throw e;
        } catch (IOException e) {
            log.error("GoodReads request failed", e);
            throw new RuntimeException(e);
        }
    }
}
