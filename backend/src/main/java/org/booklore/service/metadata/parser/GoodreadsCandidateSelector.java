package org.booklore.service.metadata.parser;

import lombok.extern.slf4j.Slf4j;
import org.booklore.model.dto.BookMetadata;
import org.booklore.model.dto.request.FetchMetadataRequest;
import org.booklore.service.metadata.match.BookMatchScorer;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Decides which Goodreads entries may be returned for a request. Kept out of
 * {@link GoodReadsParser} so the upstream parser changes stay small.
 *
 * <p>The autocomplete answer already has title, author and work for every
 * entry, so candidates are scored before any GraphQL request, and only those
 * that look like the requested book are hydrated.</p>
 */
@Slf4j
final class GoodreadsCandidateSelector {

    /** "Дыхание ветра (Песнь златовласой сирены, #2)", "Не спрашивай, зачем я здесь (Университет Междумирья  №3)". */
    private static final Pattern SERIES_SUFFIX = Pattern.compile(
            "\\s*\\(([^()]+?),?\\s*[#№]\\s*(\\d+(?:\\.\\d+)?)\\)\\s*$");
    private static final Pattern CYRILLIC = Pattern.compile("\\p{IsCyrillic}");

    /** One autocomplete entry. */
    record Candidate(String bookId, String workId, String title, String authorName, Integer ratingsCount) {
    }

    private record Scored(Candidate candidate, double score, boolean sameScript) {
    }

    private GoodreadsCandidateSelector() {
    }

    static boolean hasTitle(FetchMetadataRequest request) {
        return request.getTitle() != null && !request.getTitle().isBlank();
    }

    /**
     * Search terms, most specific first: the title forms from
     * {@link MetadataSearchUtils#titleSearchVariants}, then the title with the
     * author's surname. The surname finds short titles that are otherwise
     * buried among other books: "Тайна" alone returns books by other authors,
     * "Тайна Кузьмина" returns «Наследница драконов. Тайна».
     */
    static List<String> searchQueries(String title, String author) {
        Set<String> queries = new LinkedHashSet<>(MetadataSearchUtils.titleSearchVariants(title));
        List<String> authors = MetadataSearchUtils.authorVariants(author);
        if (!queries.isEmpty() && !authors.isEmpty()) {
            String[] tokens = authors.getFirst().split(" ");
            String surname = tokens[tokens.length - 1];
            List<String> titles = new ArrayList<>(queries);
            queries.add(titles.getFirst() + " " + surname);
            queries.add(titles.getLast() + " " + surname);
        }
        return new ArrayList<>(queries);
    }

    /**
     * Candidates that look like the requested book, best first, at most one per
     * Goodreads work, without the IDs in {@code exclude}.
     */
    static List<String> pick(FetchMetadataRequest request, List<Candidate> candidates, Set<String> exclude, int limit) {
        boolean cyrillicRequest = CYRILLIC.matcher(request.getTitle()).find();
        List<Scored> scored = new ArrayList<>();
        for (Candidate candidate : candidates) {
            if (candidate.bookId() == null || candidate.bookId().isBlank() || exclude.contains(candidate.bookId())) {
                continue;
            }
            BookMatchScorer.MatchScore score = BookMatchScorer.score(request.getTitle(), request.getAuthor(),
                    asMetadata(candidate));
            if (score.total() < BookMatchScorer.ACCEPT_THRESHOLD) {
                log.debug("GoodReads: skipping \"{}\" by {} ({})", candidate.title(), candidate.authorName(), score);
                continue;
            }
            boolean sameScript = candidate.title() != null
                    && CYRILLIC.matcher(candidate.title()).find() == cyrillicRequest;
            scored.add(new Scored(candidate, score.total(), sameScript));
        }
        scored.sort(Comparator.comparingDouble(Scored::score).reversed()
                .thenComparing(Scored::sameScript, Comparator.reverseOrder())
                .thenComparing(item -> item.candidate().ratingsCount() == null ? 0 : item.candidate().ratingsCount(),
                        Comparator.reverseOrder()));

        Set<String> works = new HashSet<>();
        List<String> ids = new ArrayList<>();
        for (Scored item : scored) {
            String work = item.candidate().workId();
            if (work != null && !work.isBlank() && !works.add(work)) {
                continue;
            }
            ids.add(item.candidate().bookId());
            if (ids.size() >= limit) {
                break;
            }
        }
        return ids;
    }

    /**
     * Final check on the hydrated book, which has the full title, all authors
     * and the series. The title is compared with its subtitle, so
     * "Мастер и Маргарита: авторский сборник" counts as a compilation.
     */
    static boolean acceptHydrated(FetchMetadataRequest request, BookMetadata metadata) {
        BookMatchScorer.MatchScore score = BookMatchScorer.score(request.getTitle(), request.getAuthor(),
                metadata.toBuilder().title(fullTitle(metadata)).build());
        if (score.total() >= BookMatchScorer.ACCEPT_THRESHOLD) {
            return true;
        }
        log.info("GoodReads: dropping \"{}\" by {} for \"{}\" ({})",
                fullTitle(metadata), metadata.getAuthors(), request.getTitle(), score);
        return false;
    }

    /**
     * The parser splits titles at the first colon. When the requested title
     * includes the part after it ("Жена на замену. Мой огненный лорд" for
     * "Жена на замену: Мой Огненный лорд"), the split is undone.
     */
    static void restoreFullTitle(FetchMetadataRequest request, BookMetadata metadata) {
        if (metadata.getSubtitle() == null || metadata.getTitle() == null) {
            return;
        }
        String full = fullTitle(metadata);
        if (BookMatchScorer.titleScore(request.getTitle(), full)
                > BookMatchScorer.titleScore(request.getTitle(), metadata.getTitle())) {
            metadata.setTitle(full);
            metadata.setSubtitle(null);
        }
    }

    /**
     * Goodreads' {@code /book/isbn/} lookup often lands on an unrelated book for
     * Russian ISBNs (in grimmory.log 215 of 350 resolved ISBNs named a foreign
     * book). The result is kept only when it matches the requested title and
     * author. Without a title there is nothing to compare, so a manual ISBN-only
     * search keeps it and the user decides.
     */
    static boolean acceptIsbnResult(FetchMetadataRequest request, String isbn, BookMetadata metadata) {
        if (!hasTitle(request)) {
            return true;
        }
        BookMatchScorer.MatchScore score = BookMatchScorer.score(request.getTitle(), request.getAuthor(),
                metadata.toBuilder().title(fullTitle(metadata)).build());
        if (score.total() >= BookMatchScorer.ACCEPT_THRESHOLD) {
            return true;
        }
        log.info("GoodReads: ISBN {} resolved to unrelated book \"{}\" by {} (score {}), ignoring it",
                isbn, fullTitle(metadata), metadata.getAuthors(), score);
        return false;
    }

    private static BookMetadata asMetadata(Candidate candidate) {
        BookMetadata.BookMetadataBuilder builder = BookMetadata.builder()
                .authors(candidate.authorName() == null ? List.of() : List.of(candidate.authorName()));
        String title = candidate.title() == null ? "" : candidate.title();
        Matcher series = SERIES_SUFFIX.matcher(title);
        if (series.find()) {
            builder.title(title.substring(0, series.start()).trim())
                    .seriesName(series.group(1).trim())
                    .seriesNumber(Float.parseFloat(series.group(2)));
        } else {
            builder.title(title);
        }
        return builder.build();
    }

    private static String fullTitle(BookMetadata metadata) {
        if (metadata.getSubtitle() == null || metadata.getSubtitle().isBlank()) {
            return metadata.getTitle();
        }
        return metadata.getTitle() + ": " + metadata.getSubtitle();
    }
}
