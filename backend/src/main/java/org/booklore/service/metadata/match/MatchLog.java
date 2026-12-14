package org.booklore.service.metadata.match;

import org.booklore.model.dto.BookMetadata;
import org.booklore.model.dto.request.FetchMetadataRequest;
import org.slf4j.Logger;

import java.util.List;
import java.util.Locale;

/**
 * Log lines that say which book a provider was asked for and which book it
 * found, with its {@link BookMatchScorer} score, so a log can be read for
 * quality and not only for counts.
 */
public final class MatchLog {

    private MatchLog() {
    }

    /** {@code Fetching LitRes metadata for "Мастер и Маргарита" by Булгаков} */
    public static void fetching(Logger log, String provider, String title, String author, String isbn) {
        log.info("Fetching {} metadata for {}", provider, wanted(title, author, isbn));
    }

    /**
     * {@code LitRes: 3 results for "…" by …; first "…" by […] (score 1.00)}, or
     * {@code LitRes: nothing found for "…" by …}.
     */
    public static void results(Logger log, String provider, FetchMetadataRequest request, List<BookMetadata> results) {
        if (request == null) {
            return;
        }
        String wanted = wanted(request.getTitle(), request.getAuthor(), request.getIsbn());
        if (results == null || results.isEmpty()) {
            log.info("{}: nothing found for {}", provider, wanted);
            return;
        }
        log.info("{}: {} result{} for {}; first {}", provider, results.size(), results.size() == 1 ? "" : "s",
                wanted, describe(results.getFirst(), request.getTitle(), request.getAuthor()));
    }

    /** {@code "Мастер и Маргарита" by [Михаил Булгаков] (score 1.00)}; no score without a requested title. */
    public static String describe(BookMetadata metadata, String title, String author) {
        if (metadata == null) {
            return "none";
        }
        String text = "\"" + metadata.getTitle() + "\" by " + metadata.getAuthors();
        if (title == null || title.isBlank()) {
            return text;
        }
        double score = BookMatchScorer.score(title, author == null || author.isBlank() ? null : author, metadata).total();
        return text + String.format(Locale.ROOT, " (score %.2f)", score);
    }

    private static String wanted(String title, String author, String isbn) {
        StringBuilder text = new StringBuilder();
        if (title != null && !title.isBlank()) {
            text.append('"').append(title.trim()).append('"');
        }
        if (author != null && !author.isBlank()) {
            text.append(text.isEmpty() ? "author " : " by ").append(author.trim());
        }
        if (isbn != null && !isbn.isBlank()) {
            text.append(text.isEmpty() ? "ISBN " : ", ISBN ").append(isbn.trim());
        }
        return text.isEmpty() ? "an empty request" : text.toString();
    }
}
