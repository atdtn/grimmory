package org.booklore.service.metadata.match;

import org.booklore.model.dto.BookMetadata;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Orders provider results by {@link BookMatchScorer} and drops the ones that
 * are another book. Used by the providers' own parsers, before and after the
 * detail pages are loaded.
 */
public final class MatchRanking {

    private record Scored(BookMetadata metadata, double score, boolean exactTitle, int position) {
    }

    private MatchRanking() {
    }

    /**
     * Final results: with a title, keeps those scoring at least
     * {@link BookMatchScorer#ACCEPT_THRESHOLD}, best first, ties in the site's
     * order; with only an author, keeps that author's books in the site's order.
     * A result without authors cannot match a requested author.
     */
    public static List<BookMetadata> rank(List<BookMetadata> results, String title, String author) {
        return rank(results, title, author, false, true);
    }

    /**
     * Search cards before their detail pages are loaded. A card is judged as if
     * its author matched when {@code authorsReliable} is false (Litnet lists the
     * uploader) or the card shows no authors; {@link #rank} checks the author
     * after the details are loaded.
     */
    public static List<BookMetadata> rankPreview(List<BookMetadata> cards, String title, String author,
                                                 boolean authorsReliable) {
        return rank(cards, title, author, true, authorsReliable);
    }

    /**
     * True when the result scores the maximum: nothing found later can rank
     * above it, so a refresh, which uses only the first result, may stop
     * loading further detail pages.
     */
    public static boolean isBestPossible(BookMetadata result, String title, String author) {
        if (result == null || title == null || title.isBlank()) {
            return false;
        }
        BookMatchScorer.MatchScore score = BookMatchScorer.score(title,
                author == null || author.isBlank() ? null : author, result);
        return score.total() >= 1.0 - 1e-9 && !score.compilation();
    }

    private static List<BookMetadata> rank(List<BookMetadata> results, String title, String author,
                                           boolean preview, boolean authorsReliable) {
        if (results == null || results.isEmpty()) {
            return List.of();
        }
        boolean hasTitle = title != null && !title.isBlank();
        boolean hasAuthor = author != null && !author.isBlank();
        if (!hasTitle && !hasAuthor) {
            return results;
        }
        List<Scored> kept = new ArrayList<>();
        for (int i = 0; i < results.size(); i++) {
            BookMetadata metadata = results.get(i);
            if (metadata == null) {
                continue;
            }
            boolean hasAuthors = metadata.getAuthors() != null && !metadata.getAuthors().isEmpty();
            boolean assumeAuthor = hasAuthor && preview && (!authorsReliable || !hasAuthors);
            if (!hasTitle) {
                if (assumeAuthor || BookMatchScorer.authorScore(author, metadata.getAuthors()) > 0) {
                    kept.add(new Scored(metadata, 0, false, i));
                }
                continue;
            }
            BookMetadata judged = assumeAuthor
                    ? metadata.toBuilder().authors(BookMatchScorer.splitAuthors(author)).build()
                    : metadata;
            BookMatchScorer.MatchScore score = BookMatchScorer.score(title, hasAuthor ? author : null, judged);
            if (score.total() >= BookMatchScorer.ACCEPT_THRESHOLD) {
                kept.add(new Scored(metadata, score.total(), score.title() >= 1.0 && !score.compilation(), i));
            }
        }
        // A partial title ("Мастер и Маргарита. Окончание", "Чужой мир. Ломая грани")
        // is only a fallback: once the exact title is among the results, the
        // rest are other books or other editions.
        if (!preview && kept.stream().anyMatch(Scored::exactTitle)) {
            kept.removeIf(item -> !item.exactTitle());
        }
        kept.sort(Comparator.comparingDouble(Scored::score).reversed().thenComparingInt(Scored::position));
        return kept.stream().map(Scored::metadata).toList();
    }
}
