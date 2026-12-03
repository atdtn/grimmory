package org.booklore.service.metadata.parser;

import lombok.extern.slf4j.Slf4j;
import org.booklore.model.dto.Book;
import org.booklore.model.dto.BookMetadata;
import org.booklore.model.dto.request.FetchMetadataRequest;
import org.booklore.model.dto.settings.MetadataProviderSettings;
import org.booklore.model.enums.MetadataProvider;
import org.booklore.service.appsettings.AppSettingService;
import org.booklore.service.metadata.match.MatchRanking;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Metadata provider for labirint.ru.
 *
 * <p>Labirint has no public search API; search results and details are HTML.
 * Search cards carry title, authors, cover, publisher and series. The detail
 * page adds ISBN, page count, publication year, annotation and rating. The top
 * search results are hydrated from detail pages because those bibliographic
 * fields are the reason to use Labirint.</p>
 */
@Service
@Slf4j
public class LabirintParser implements BookParser, DetailedMetadataProvider {

    private static final String SITE_BASE = "https://www.labirint.ru";
    private static final String USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";
    private static final int REQUEST_TIMEOUT_SECONDS = 20;
    private static final int MAX_RETRIES = 3;
    private static final int MAX_RESULTS = 10;
    private static final int MAX_HYDRATED_RESULTS = 3;
    private static final long DEFAULT_REQUEST_INTERVAL_MS = 1_000L;
    private static final long MAX_RETRY_DELAY_MS = 30_000L;
    private static final int MAX_AUTHOR_PROFILES = 2;
    private static final int MAX_AUTHOR_PAGES = 5;
    private static final int TITLE_EXACT = 2;
    private static final int TITLE_LAST_SEGMENT = 1;
    private static final Pattern AUTHOR_HREF_PATTERN = Pattern.compile("/authors/(\\d+)/?");
    private static final Pattern TITLE_SEGMENT_SEPARATOR = Pattern.compile("\\s*[.:]\\s+");
    private static final Pattern NUMERIC_ID_PATTERN = Pattern.compile("\\d+");
    private static final Pattern ISBN_PATTERN = Pattern.compile(
            "(97[89][\\d-]{10,17}|[\\d-]{9,13}[0-9Xx])");
    private static final Pattern YEAR_PATTERN = Pattern.compile("\\b(1[0-9]{3}|20[0-9]{2})\\b");
    private static final Pattern DIGITS_PATTERN = Pattern.compile("\\d+");

    private final AppSettingService appSettingService;
    private final HttpClient httpClient;
    private final long requestIntervalMs;
    private final Map<String, String> cookies = new LinkedHashMap<>();
    private long nextRequestAt;

    @Autowired
    public LabirintParser(AppSettingService appSettingService, HttpClient httpClient) {
        this(appSettingService, httpClient, DEFAULT_REQUEST_INTERVAL_MS);
    }

    LabirintParser(AppSettingService appSettingService,
                   HttpClient httpClient,
                   long requestIntervalMs) {
        this.appSettingService = appSettingService;
        this.httpClient = httpClient;
        this.requestIntervalMs = Math.max(0L, requestIntervalMs);
    }

    private Optional<MetadataProviderSettings.Labirint> getSettings() {
        var appSettings = appSettingService.getAppSettings();
        if (appSettings == null || appSettings.getMetadataProviderSettings() == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(appSettings.getMetadataProviderSettings().getLabirint());
    }

    @Override
    public boolean isEnabled() {
        return getSettings().map(MetadataProviderSettings.Labirint::isEnabled).orElse(false);
    }

    @Override
    public List<BookMetadata> fetchMetadata(Book book, FetchMetadataRequest request) {
        return find(book, request, false);
    }

    /**
     * @param topOnly only the first result is needed (refresh): detail loading
     *                stops at the first result that scores the maximum or has
     *                the requested ISBN
     */
    private List<BookMetadata> find(Book book, FetchMetadataRequest request, boolean topOnly) {
        if (!isEnabled()) {
            log.debug("Labirint provider is disabled");
            return List.of();
        }

        String title = trimToNull(request.getTitle());
        String author = trimToNull(request.getAuthor());
        String isbn = trimToNull(request.getIsbn());
        if (title == null && author == null && isbn == null) {
            log.debug("Empty search query for Labirint");
            return List.of();
        }

        log.info("Fetching Labirint metadata for book: {}",
                book != null ? book.getTitle() : title);

        List<BookMetadata> results = List.of();
        if (isbn != null) {
            results = searchProducts(MetadataSearchUtils.isbnVariants(isbn), title, author, isbn, topOnly);
        }
        // Product search ranks in-stock goods first and is fuzzy, so books that
        // are out of print often never appear in it. The author's catalogue page
        // lists every edition, so it is the reliable source when both a title
        // and an author are known.
        if (results.isEmpty() && title != null && author != null) {
            results = searchAuthorCatalog(title, author, isbn != null, topOnly);
        }
        if (results.isEmpty()) {
            results = searchProducts(buildSearchQueries(title, author, null), title, author, isbn, topOnly);
        }

        if (results.isEmpty()) {
            log.info("No Labirint results found for query: {}",
                    title != null ? title : (author != null ? author : isbn));
            return List.of();
        }

        log.info("Found {} Labirint results for query: {}", results.size(),
                title != null ? title : (author != null ? author : isbn));
        return results;
    }

    private List<BookMetadata> searchProducts(List<String> queries, String title, String author, String isbn,
                                              boolean topOnly) {
        List<BookMetadata> results = List.of();
        for (String query : queries) {
            List<BookMetadata> cards = search(query);
            if (cards.isEmpty()) {
                continue;
            }
            List<BookMetadata> candidates = MatchRanking.rankPreview(cards, title, author, true);
            if (candidates.isEmpty()) {
                continue;
            }
            List<BookMetadata> hydrated = hydrate(candidates,
                    isbn != null ? MAX_RESULTS : MAX_HYDRATED_RESULTS,
                    metadata -> topOnly && (isbn != null
                            ? isbnMatches(metadata, isbn)
                            : MatchRanking.isBestPossible(metadata, title, author)));
            if (isbn != null) {
                List<BookMetadata> exact = hydrated.stream()
                        .filter(metadata -> isbnMatches(metadata, isbn))
                        .toList();
                if (!exact.isEmpty()) {
                    results = exact;
                    break;
                }
                // ISBN is a hard filter: a fuzzy search result must not be
                // returned as the requested edition.
                continue;
            }
            results = MatchRanking.rank(hydrated, title, author);
            if (!results.isEmpty()) {
                break;
            }
        }
        return results;
    }

    /**
     * Finds the author through the "Авторы" tab of the search, then matches the
     * title against every edition listed on the author's page.
     *
     * @param exactTitleOnly when an ISBN was supplied but no edition with that
     *                       ISBN exists, only an exact title is accepted
     */
    private List<BookMetadata> searchAuthorCatalog(String title, String author, boolean exactTitleOnly,
                                                   boolean topOnly) {
        String wantedTitle = MetadataSearchUtils.cleanTitle(title);
        if (wantedTitle == null) {
            return List.of();
        }
        for (String singleAuthor : splitAuthors(author)) {
            for (String profileId : findAuthorProfiles(singleAuthor)) {
                List<BookMetadata> matches = findTitleInAuthorCatalog(profileId, wantedTitle, exactTitleOnly);
                if (!matches.isEmpty()) {
                    log.debug("Labirint author catalogue {} matched {} edition(s) of '{}'",
                            profileId, matches.size(), title);
                    List<BookMetadata> ranked = MatchRanking.rank(
                            hydrate(matches.subList(0, Math.min(matches.size(), MAX_RESULTS)), MAX_HYDRATED_RESULTS,
                                    metadata -> topOnly && MatchRanking.isBestPossible(metadata, title, author)),
                            title, author);
                    if (!ranked.isEmpty()) {
                        return ranked;
                    }
                }
            }
        }
        return List.of();
    }

    private List<String> splitAuthors(String author) {
        List<String> authors = new ArrayList<>();
        for (String part : author.split("[,;]")) {
            addIfNotBlank(authors, part.trim());
        }
        return authors;
    }

    private List<String> findAuthorProfiles(String author) {
        // Only multi-word variants: a bare first name or surname matches too many people.
        List<String> queries = MetadataSearchUtils.authorVariants(author).stream()
                .filter(variant -> variant.contains(" "))
                .toList();
        if (queries.isEmpty()) {
            queries = List.of(author.trim());
        }
        for (String query : queries) {
            String encoded = URLEncoder.encode(query, StandardCharsets.UTF_8).replace("+", "%20");
            String html = getHtml(SITE_BASE + "/search/" + encoded + "/?stype=1&nrd=0");
            if (html == null || html.isBlank()) {
                continue;
            }
            List<String> ids = new ArrayList<>();
            for (Element link : Jsoup.parse(html).select("a.rubric-list-item[href]")) {
                Matcher matcher = AUTHOR_HREF_PATTERN.matcher(link.attr("href"));
                String name = text(link.selectFirst(".rubric-item-name"));
                if (matcher.find() && authorProfileMatches(name, author) && !ids.contains(matcher.group(1))) {
                    ids.add(matcher.group(1));
                }
                if (ids.size() >= MAX_AUTHOR_PROFILES) {
                    break;
                }
            }
            if (!ids.isEmpty()) {
                return ids;
            }
        }
        return List.of();
    }

    /**
     * Profile names are "Фамилия Имя Отчество". The query may be in any order
     * and with or without a patronymic, so at least two query words (or the
     * only one) must appear in the profile name.
     */
    private boolean authorProfileMatches(String profileName, String author) {
        if (profileName == null) {
            return false;
        }
        Set<String> profileTokens = Set.of(MetadataSearchUtils.normalizeText(profileName).split(" "));
        String[] queryTokens = MetadataSearchUtils.normalizeText(author).split(" ");
        long matched = java.util.Arrays.stream(queryTokens).filter(profileTokens::contains).count();
        return matched >= Math.min(2, queryTokens.length);
    }

    private List<BookMetadata> findTitleInAuthorCatalog(String profileId, String wantedTitle, boolean exactTitleOnly) {
        Map<String, BookMetadata> books = new LinkedHashMap<>();
        for (int page = 1; page <= MAX_AUTHOR_PAGES; page++) {
            String url = SITE_BASE + "/authors/" + profileId + "/" + (page > 1 ? "?page=" + page : "");
            String html = getHtml(url);
            if (html == null || html.isBlank()) {
                break;
            }
            int before = books.size();
            for (Element card : Jsoup.parse(html).select("[data-product-id][data-name]")) {
                if (!isBookCard(card)) {
                    continue;
                }
                BookMetadata metadata = mapAuthorCard(card);
                if (metadata != null) {
                    books.putIfAbsent(metadata.getLabirintId(), metadata);
                }
            }
            boolean exactFound = books.values().stream()
                    .anyMatch(book -> titleMatchScore(book.getTitle(), wantedTitle) == TITLE_EXACT);
            if (books.size() == before || exactFound) {
                break;
            }
        }

        int minimumScore = exactTitleOnly ? TITLE_EXACT : TITLE_LAST_SEGMENT;
        return books.values().stream()
                .filter(book -> titleMatchScore(book.getTitle(), wantedTitle) >= minimumScore)
                .sorted(java.util.Comparator.comparingInt(
                        (BookMetadata book) -> titleMatchScore(book.getTitle(), wantedTitle)).reversed())
                .toList();
    }

    /**
     * {@link #TITLE_EXACT} for the same title, {@link #TITLE_LAST_SEGMENT} when
     * only the part after a series prefix matches ("Отражение не меня. Сердце
     * Оххарона" for "Сердце Оххарона", or the other way round), 0 otherwise.
     */
    private int titleMatchScore(String candidateTitle, String wantedTitle) {
        String candidate = MetadataSearchUtils.normalizeText(MetadataSearchUtils.cleanTitle(candidateTitle));
        String wanted = MetadataSearchUtils.normalizeText(wantedTitle);
        if (candidate.isEmpty() || wanted.isEmpty()) {
            return 0;
        }
        if (candidate.equals(wanted)) {
            return TITLE_EXACT;
        }
        String candidateLast = MetadataSearchUtils.normalizeText(lastTitleSegment(candidateTitle));
        String wantedLast = MetadataSearchUtils.normalizeText(lastTitleSegment(wantedTitle));
        if (candidateLast.equals(wanted) || wantedLast.equals(candidate)
                || (!candidateLast.isEmpty() && candidateLast.equals(wantedLast))) {
            return TITLE_LAST_SEGMENT;
        }
        return 0;
    }

    private String lastTitleSegment(String title) {
        String cleaned = MetadataSearchUtils.cleanTitle(title);
        if (cleaned == null) {
            return "";
        }
        String[] segments = TITLE_SEGMENT_SEPARATOR.split(cleaned);
        return segments[segments.length - 1];
    }

    private BookMetadata mapAuthorCard(Element card) {
        String id = trimToNull(card.attr("data-product-id"));
        String title = trimToNull(card.attr("data-name"));
        if (id == null || title == null) {
            return null;
        }

        // The cover link title is "Автор, Соавтор - Название".
        List<String> authors = new ArrayList<>();
        Element coverLink = card.selectFirst("a.cover[title]");
        String coverTitle = coverLink != null ? coverLink.attr("title") : "";
        String suffix = " - " + title;
        if (coverTitle.endsWith(suffix)) {
            for (String name : coverTitle.substring(0, coverTitle.length() - suffix.length()).split(",")) {
                addIfNotBlank(authors, name.trim());
            }
        }

        Element cover = card.selectFirst("img.book-img-cover[data-src]");
        if (cover == null) {
            cover = card.selectFirst("img.book-img-cover");
        }
        String coverUrl = cover != null
                ? firstNonBlank(cover.attr("data-src"), cover.attr("src"))
                : null;

        Set<String> categories = new LinkedHashSet<>();
        addIfNotBlank(categories, card.attr("data-maingenre-name"));

        return BookMetadata.builder()
                .provider(MetadataProvider.LABIRINT)
                .labirintId(id)
                .title(title)
                .authors(authors)
                .thumbnailUrl(normalizeUrl(coverUrl))
                .externalUrl(SITE_BASE + "/books/" + id + "/")
                .publisher(blankToNull(card.attr("data-pubhouse")))
                .seriesName(blankToNull(card.attr("data-series")))
                .categories(categories)
                .build();
    }

    @Override
    public BookMetadata fetchTopMetadata(Book book, FetchMetadataRequest request) {
        BookMetadata stored = StoredIdLookup.load(book, BookMetadata::getLabirintId, this::fetchDetailedMetadata, "Labirint");
        if (stored != null) {
            return stored;
        }
        List<BookMetadata> results = find(book, request, true);
        return results.isEmpty() ? null : results.getFirst();
    }

    @Override
    public BookMetadata fetchDetailedMetadata(String providerItemId) {
        if (!isEnabled() || providerItemId == null
                || !NUMERIC_ID_PATTERN.matcher(providerItemId.trim()).matches()) {
            return null;
        }

        String id = providerItemId.trim();
        String html = getHtml(SITE_BASE + "/books/" + id + "/");
        if (html == null || html.isBlank()) {
            log.warn("Labirint details response was empty for book {}", id);
            return null;
        }

        try {
            return parseDetails(Jsoup.parse(html), id);
        } catch (RuntimeException e) {
            log.warn("Failed to parse Labirint details for book {}", id, e);
            return null;
        }
    }

    private List<String> buildSearchQueries(String title, String author, String isbn) {
        Set<String> queries = new LinkedHashSet<>();
        if (isbn != null) {
            queries.addAll(MetadataSearchUtils.isbnVariants(isbn));
        }
        if (title != null && author != null) {
            queries.add(title + " " + author);
        }
        if (title != null) {
            queries.add(title);
        }
        if (author != null && title == null) {
            queries.addAll(MetadataSearchUtils.authorVariants(author));
        }
        return new ArrayList<>(queries);
    }

    private List<BookMetadata> search(String query) {
        String encoded = URLEncoder.encode(query, StandardCharsets.UTF_8)
                .replace("+", "%20");
        String url = SITE_BASE + "/search/" + encoded + "/";
        log.debug("Searching Labirint: {}", url);

        String html = getHtml(url);
        if (html == null || html.isBlank()) {
            return List.of();
        }

        Document document = Jsoup.parse(html);
        List<BookMetadata> results = new ArrayList<>();
        Set<String> seenIds = new LinkedHashSet<>();
        for (Element card : document.select("div.product-card[data-product-id]")) {
            if (!isBookCard(card)) {
                continue;
            }
            BookMetadata metadata = mapSearchCard(card);
            if (metadata != null && seenIds.add(metadata.getLabirintId())) {
                results.add(metadata);
                if (results.size() >= MAX_RESULTS) {
                    break;
                }
            }
        }
        return results;
    }

    private boolean isBookCard(Element card) {
        String dir = card.attr("data-dir");
        String sgenre = card.attr("data-sgenre-name");
        Element link = card.selectFirst("a.product-card__name[href]");
        String href = link != null ? link.attr("href") : "";
        return "books".equalsIgnoreCase(dir)
                || "книга".equalsIgnoreCase(sgenre)
                || href.startsWith("/books/");
    }

    private BookMetadata mapSearchCard(Element card) {
        String id = trimToNull(card.attr("data-product-id"));
        if (id == null) {
            return null;
        }
        String title = firstNonBlank(card.attr("data-name"),
                text(card.selectFirst("a.product-card__name")));
        if (title == null) {
            return null;
        }

        List<String> authors = new ArrayList<>();
        for (Element author : card.select(".product-card__author a")) {
            addIfNotBlank(authors, text(author));
        }

        Element cover = card.selectFirst("img.book-img-cover[data-src]");
        if (cover == null) {
            cover = card.selectFirst("img.book-img-cover");
        }
        String coverUrl = cover != null
                ? firstNonBlank(cover.attr("data-src"), cover.attr("src"))
                : null;

        Set<String> categories = new LinkedHashSet<>();
        addIfNotBlank(categories, card.attr("data-maingenre-name"));

        Integer reviewCount = firstInteger(text(card.selectFirst(".product-card__rating-reviews")));

        return BookMetadata.builder()
                .provider(MetadataProvider.LABIRINT)
                .labirintId(id)
                .title(title)
                .authors(authors)
                .thumbnailUrl(normalizeUrl(coverUrl))
                .externalUrl(SITE_BASE + "/books/" + id + "/")
                .publisher(blankToNull(card.attr("data-pubhouse")))
                .seriesName(blankToNull(card.attr("data-series")))
                .categories(categories)
                .labirintReviewCount(reviewCount != null && reviewCount > 0 ? reviewCount : null)
                .build();
    }

    private List<BookMetadata> hydrate(List<BookMetadata> cards, int hydrationLimit,
                                       java.util.function.Predicate<BookMetadata> enough) {
        List<BookMetadata> results = new ArrayList<>(cards.size());
        boolean stop = false;
        for (int i = 0; i < cards.size(); i++) {
            BookMetadata card = cards.get(i);
            if (!stop && i < hydrationLimit && card.getLabirintId() != null) {
                BookMetadata details = fetchDetailedMetadata(card.getLabirintId());
                BookMetadata result = details != null ? merge(card, details) : card;
                results.add(result);
                stop = details != null && enough.test(result);
            } else {
                results.add(card);
            }
        }
        return results;
    }

    /**
     * Detail pages are authoritative for bibliographic fields, but should not
     * erase useful values that only the search card carried.
     */
    private BookMetadata merge(BookMetadata card, BookMetadata details) {
        Set<String> categories = details.getCategories() != null && !details.getCategories().isEmpty()
                ? details.getCategories() : card.getCategories();
        List<String> authors = details.getAuthors() != null && !details.getAuthors().isEmpty()
                ? details.getAuthors() : card.getAuthors();
        return details.toBuilder()
                .authors(authors)
                .description(firstNonBlank(details.getDescription(), card.getDescription()))
                .thumbnailUrl(firstNonBlank(details.getThumbnailUrl(), card.getThumbnailUrl()))
                .publisher(firstNonBlank(details.getPublisher(), card.getPublisher()))
                .seriesName(firstNonBlank(details.getSeriesName(), card.getSeriesName()))
                .pageCount(details.getPageCount() != null ? details.getPageCount() : card.getPageCount())
                .isbn13(firstNonBlank(details.getIsbn13(), card.getIsbn13()))
                .isbn10(firstNonBlank(details.getIsbn10(), card.getIsbn10()))
                .publishedDate(details.getPublishedDate() != null ? details.getPublishedDate() : card.getPublishedDate())
                .categories(categories)
                .language(firstNonBlank(details.getLanguage(), card.getLanguage()))
                .labirintRating(details.getLabirintRating() != null ? details.getLabirintRating() : card.getLabirintRating())
                .labirintReviewCount(details.getLabirintReviewCount() != null
                        ? details.getLabirintReviewCount() : card.getLabirintReviewCount())
                .build();
    }

    private BookMetadata parseDetails(Document document, String id) {
        List<String> authors = new ArrayList<>();
        Element authorLabel = findFeatureLabel(document, "Автор");
        if (authorLabel != null && authorLabel.parent() != null) {
            for (Element author : authorLabel.parent().select("a[href*=/authors/]")) {
                addIfNotBlank(authors, text(author));
            }
        }

        String title = extractTitle(document, authors);
        if (title == null) {
            return null;
        }

        Set<String> categories = new LinkedHashSet<>();
        for (Element genre : document.select("a[href*=/genres/] span[itemprop=name]")) {
            addIfNotBlank(categories, text(genre));
        }

        Element publisherLabel = findFeatureLabel(document, "Издательство");
        String publisher = null;
        LocalDate publishedDate = null;
        if (publisherLabel != null && publisherLabel.parent() != null) {
            Element publisherLink = publisherLabel.parent().selectFirst("a[href*=/pubhouse/]");
            publisher = text(publisherLink);
            Matcher year = YEAR_PATTERN.matcher(publisherLabel.parent().text());
            if (year.find()) {
                publishedDate = LocalDate.of(Integer.parseInt(year.group(1)), 1, 1);
            }
        }

        Element seriesLabel = findFeatureLabel(document, "Серия");
        String series = seriesLabel != null && seriesLabel.parent() != null
                ? text(seriesLabel.parent().selectFirst("a[href*=/series/]"))
                : null;

        Element pagesLabel = findFeatureLabel(document, "Страниц");
        Integer pageCount = pagesLabel != null && pagesLabel.parent() != null
                ? firstInteger(pagesLabel.parent().text())
                : null;

        String isbn = text(document.selectFirst("meta[itemprop=isbn]"));
        if (isbn == null) {
            isbn = extractIsbn(document);
        }

        String cover = text(document.selectFirst("meta[property=og:image]"));
        String ratingText = text(document.selectFirst("meta[itemprop=ratingValue]"));
        String reviewText = text(document.selectFirst("meta[itemprop=reviewCount]"));

        BookMetadata.BookMetadataBuilder builder = BookMetadata.builder()
                .provider(MetadataProvider.LABIRINT)
                .labirintId(id)
                .title(title)
                .authors(authors)
                .description(extractAnnotation(document))
                .publishedDate(publishedDate)
                .publisher(publisher)
                .seriesName(series)
                .pageCount(pageCount != null && pageCount > 0 ? pageCount : null)
                .thumbnailUrl(normalizeUrl(cover))
                .externalUrl(canonicalUrl(document, id))
                .categories(categories)
                .labirintRating(parseDouble(ratingText))
                .labirintReviewCount(parseInteger(reviewText));

        applyIsbn(builder, isbn);
        return builder.build();
    }

    private String extractTitle(Document document, List<String> authors) {
        String h1 = text(document.selectFirst("h1[itemprop=name]"));
        if (h1 != null) {
            String cleaned = stripAuthorSuffix(h1, authors);
            if (cleaned != null) {
                return cleaned;
            }
        }

        String ogTitle = text(document.selectFirst("meta[property=og:title]"));
        if (ogTitle != null) {
            String value = ogTitle.startsWith("Книга:")
                    ? ogTitle.substring("Книга:".length()).trim()
                    : ogTitle;
            int separator = value.lastIndexOf(" - ");
            if (separator > 0) {
                value = value.substring(0, separator).trim();
            }
            int cut = value.indexOf(". Купить");
            if (cut > 0) {
                value = value.substring(0, cut).trim();
            }
            return trimToNull(value);
        }
        return null;
    }

    private String stripAuthorSuffix(String h1, List<String> authors) {
        String title = h1.trim();
        int separator = title.lastIndexOf(": ");
        if (separator <= 0) {
            return title;
        }
        // "Страшная сказка о сером волке: Гусейнова, Медведева": every
        // comma-separated part of the suffix has to name one of the authors.
        String[] parts = title.substring(separator + 2).split(",");
        for (String part : parts) {
            String normalizedPart = MetadataSearchUtils.normalizeText(part);
            if (normalizedPart.isBlank() || !namesAnAuthor(normalizedPart, authors)) {
                return title;
            }
        }
        return trimToNull(title.substring(0, separator));
    }

    private static boolean namesAnAuthor(String normalizedPart, List<String> authors) {
        for (String author : authors) {
            String normalizedAuthor = MetadataSearchUtils.normalizeText(author);
            boolean allTokensPresent = true;
            for (String token : normalizedPart.split(" ")) {
                if (!normalizedAuthor.contains(token)) {
                    allTokensPresent = false;
                    break;
                }
            }
            if (allTokensPresent) {
                return true;
            }
        }
        return false;
    }

    private String extractAnnotation(Document document) {
        Element annotation = document.selectFirst("#annotation");
        if (annotation == null) {
            return null;
        }

        Element largest = null;
        int largestLength = 0;
        for (Element block : annotation.select("div")) {
            String text = block.text().trim();
            if (text.length() > largestLength) {
                largestLength = text.length();
                largest = block;
            }
        }
        String text = largest != null ? largest.text() : annotation.text();
        text = text.replaceFirst("^Аннотация\\s*", "")
                .replaceFirst("\\s*(Свернуть|Развернуть)\\s*$", "")
                .trim();
        return text.isEmpty() ? null : text;
    }

    private String extractIsbn(Document document) {
        Element label = findFeatureLabel(document, "ISBN");
        if (label == null || label.parent() == null) {
            return null;
        }
        Matcher matcher = ISBN_PATTERN.matcher(label.parent().text());
        return matcher.find() ? matcher.group(1) : null;
    }

    private Element findFeatureLabel(Document document, String label) {
        for (Element element : document.select("div")) {
            String ownText = element.ownText().replace(":", "").trim();
            if (label.equalsIgnoreCase(ownText)) {
                return element;
            }
        }
        return null;
    }

    private void applyIsbn(BookMetadata.BookMetadataBuilder builder, String rawIsbn) {
        if (rawIsbn == null) {
            return;
        }
        Matcher matcher = ISBN_PATTERN.matcher(rawIsbn);
        String isbn = matcher.find() ? matcher.group(1) : null;
        if (isbn == null) {
            return;
        }
        String cleaned = isbn.replaceAll("[^0-9Xx]", "");
        if (cleaned.endsWith("x")) {
            cleaned = cleaned.substring(0, cleaned.length() - 1) + "X";
        }
        if (cleaned.length() == 13) {
            builder.isbn13(cleaned);
        } else if (cleaned.length() == 10) {
            builder.isbn10(cleaned);
        }
    }

    private boolean isbnMatches(BookMetadata metadata, String isbn) {
        String normalized = normalizeIsbn(isbn);
        if (normalized == null) {
            return false;
        }
        String requested13 = toIsbn13(normalized);
        String metadata13 = toIsbn13(normalizeIsbn(metadata.getIsbn13()));
        String metadata10 = normalizeIsbn(metadata.getIsbn10());
        return normalized.equals(metadata.getIsbn10())
                || normalized.equals(metadata.getIsbn13())
                || (requested13 != null && requested13.equals(metadata13))
                || (metadata10 != null && requested13 != null
                && requested13.equals(toIsbn13(metadata10)));
    }

    private String normalizeIsbn(String isbn) {
        if (isbn == null) {
            return null;
        }
        String cleaned = isbn.replaceAll("[^0-9Xx]", "");
        if (cleaned.endsWith("x")) {
            cleaned = cleaned.substring(0, cleaned.length() - 1) + "X";
        }
        return cleaned.isEmpty() ? null : cleaned;
    }

    private String toIsbn13(String isbn) {
        if (isbn == null) {
            return null;
        }
        if (isbn.length() == 13) {
            return isbn;
        }
        if (isbn.length() != 10) {
            return null;
        }
        String core = "978" + isbn.substring(0, 9);
        int sum = 0;
        for (int i = 0; i < core.length(); i++) {
            int digit = core.charAt(i) - '0';
            sum += (i % 2 == 0) ? digit : digit * 3;
        }
        int check = (10 - (sum % 10)) % 10;
        return core + check;
    }

    private String canonicalUrl(Document document, String id) {
        Element canonical = document.selectFirst("link[rel=canonical]");
        String href = canonical != null ? trimToNull(canonical.attr("href")) : null;
        return href != null ? href : SITE_BASE + "/books/" + id + "/";
    }

    private String normalizeUrl(String url) {
        if (url == null || url.isBlank()) {
            return null;
        }
        if (url.startsWith("//")) {
            return "https:" + url;
        }
        if (url.startsWith("/")) {
            return SITE_BASE + url;
        }
        return url;
    }

    private String getHtml(String url) {
        return executeRequest(url);
    }

    private synchronized String executeRequest(String url) {
        for (int attempt = 1; attempt <= MAX_RETRIES; attempt++) {
            try {
                if (!waitForRequestInterval()) {
                    return null;
                }
                HttpRequest request = buildRequest(url);
                HttpResponse<String> response;
                try {
                    response = httpClient.send(
                            request,
                            HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8)
                    );
                } finally {
                    markRequestFinished();
                }
                storeCookies(response);
                int status = response.statusCode();
                if (status >= 200 && status < 300) {
                    return response.body();
                }
                if (status == 404) {
                    log.debug("Labirint resource not found: {}", url);
                    return null;
                }
                if (isRetryable(status) && attempt < MAX_RETRIES) {
                    long delay = retryDelayMillis(response, attempt);
                    log.warn("Labirint request failed with status {} (attempt {}/{}), retrying in {} ms",
                            status, attempt, MAX_RETRIES, delay);
                    if (!sleep(delay)) {
                        return null;
                    }
                    continue;
                }
                log.error("Labirint request failed with status {} for {}", status, url);
                return null;
            } catch (IOException e) {
                if (attempt < MAX_RETRIES) {
                    log.warn("Labirint request failed (attempt {}/{}): {}", attempt, MAX_RETRIES, e.getMessage());
                    if (!sleep(1000L * attempt)) {
                        return null;
                    }
                } else {
                    log.error("Failed to query Labirint after {} attempts", MAX_RETRIES, e);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                log.warn("Labirint request interrupted");
                return null;
            }
        }
        return null;
    }

    private HttpRequest buildRequest(String url) {
        HttpRequest.Builder builder = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .timeout(Duration.ofSeconds(REQUEST_TIMEOUT_SECONDS))
                .header("User-Agent", USER_AGENT)
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .header("Accept-Language", "ru-RU,ru;q=0.9")
                .header("Referer", SITE_BASE + "/");
        if (!cookies.isEmpty()) {
            builder.header("Cookie", cookieHeader());
        }
        return builder.GET().build();
    }

    private boolean waitForRequestInterval() {
        if (requestIntervalMs <= 0) {
            return true;
        }
        long now = System.currentTimeMillis();
        return now >= nextRequestAt || sleep(nextRequestAt - now);
    }

    private void markRequestFinished() {
        if (requestIntervalMs > 0) {
            nextRequestAt = System.currentTimeMillis() + requestIntervalMs;
        }
    }

    private long retryDelayMillis(HttpResponse<String> response, int attempt) {
        return Math.min(MAX_RETRY_DELAY_MS,
                response.headers().firstValue("Retry-After")
                        .map(value -> {
                            try {
                                return Math.max(0L, Long.parseLong(value.trim()) * 1000L);
                            } catch (NumberFormatException e) {
                                return null;
                            }
                        })
                        .orElse(1000L * attempt));
    }

    private boolean isRetryable(int status) {
        return status == 403 || status == 429 || status >= 500;
    }

    private void storeCookies(HttpResponse<String> response) {
        if (response.headers() == null) {
            return;
        }
        for (String header : response.headers().allValues("Set-Cookie")) {
            int separator = header.indexOf(';');
            String pair = separator >= 0 ? header.substring(0, separator) : header;
            int equals = pair.indexOf('=');
            if (equals > 0) {
                cookies.put(pair.substring(0, equals).trim(), pair.substring(equals + 1).trim());
            }
        }
    }

    private String cookieHeader() {
        return cookies.entrySet().stream()
                .map(entry -> entry.getKey() + "=" + entry.getValue())
                .reduce((left, right) -> left + "; " + right)
                .orElse("");
    }

    private boolean sleep(long millis) {
        if (millis <= 0) {
            return true;
        }
        try {
            Thread.sleep(millis);
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private static String text(Element element) {
        if (element == null) {
            return null;
        }
        String value = "meta".equalsIgnoreCase(element.tagName()) && element.hasAttr("content")
                ? element.attr("content")
                : element.text();
        return trimToNull(value);
    }

    private static String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value.trim();
            }
        }
        return null;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static void addIfNotBlank(List<String> values, String value) {
        if (value != null && !value.isBlank() && !values.contains(value)) {
            values.add(value);
        }
    }

    private static void addIfNotBlank(Set<String> values, String value) {
        if (value != null && !value.isBlank()) {
            values.add(value);
        }
    }

    private static Integer firstInteger(String value) {
        if (value == null) {
            return null;
        }
        Matcher matcher = DIGITS_PATTERN.matcher(value.replaceAll("[\\s\\u00a0]", ""));
        return matcher.find() ? parseInteger(matcher.group()) : null;
    }

    private static Integer parseInteger(String value) {
        if (value == null) {
            return null;
        }
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static Double parseDouble(String value) {
        if (value == null) {
            return null;
        }
        try {
            return Double.parseDouble(value.trim().replace(',', '.'));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
