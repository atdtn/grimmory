package org.booklore.service.metadata.match;

import lombok.extern.slf4j.Slf4j;
import org.booklore.model.dto.BookMetadata;
import org.booklore.model.enums.MetadataProvider;

import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.function.Function;

/**
 * Last check before a provider's top result is applied to a library book
 * without review (metadata refresh, bookdrop, reviews). Works for every
 * provider, including ones whose own search is not scored.
 */
@Slf4j
public final class RefreshMatchGuard {

    private static final List<Function<BookMetadata, String>> PROVIDER_IDS = List.of(
            BookMetadata::getGoodreadsId, BookMetadata::getAsin, BookMetadata::getGoogleId,
            BookMetadata::getHardcoverId, BookMetadata::getOpenlibraryId, BookMetadata::getComicvineId,
            BookMetadata::getDoubanId, BookMetadata::getLubimyczytacId, BookMetadata::getRanobedbId,
            BookMetadata::getAudibleId, BookMetadata::getApplebooksId, BookMetadata::getLitresId,
            BookMetadata::getFantasyWorldsId, BookMetadata::getLitnetId, BookMetadata::getLabirintId,
            BookMetadata::getFb2TopId);

    private RefreshMatchGuard() {
    }

    /**
     * Accepts the candidate when the book has no title to compare, when an ISBN
     * or a stored provider ID is the same, or when {@link BookMatchScorer} rates
     * it at least {@link BookMatchScorer#ACCEPT_THRESHOLD}.
     */
    public static boolean accept(MetadataProvider provider, BookMetadata book, BookMetadata candidate) {
        if (candidate == null || book == null || book.getTitle() == null || book.getTitle().isBlank()) {
            return true;
        }
        if (sameIsbn(book, candidate) || sameProviderId(book, candidate)) {
            return true;
        }
        String author = book.getAuthors() == null || book.getAuthors().isEmpty()
                ? null : String.join(", ", book.getAuthors());
        BookMatchScorer.MatchScore score = BookMatchScorer.score(book.getTitle(), author, candidate);
        if (score.total() >= BookMatchScorer.ACCEPT_THRESHOLD) {
            return true;
        }
        log.info("Rejected {} candidate \"{}\" by {} for \"{}\" by {} ({})", provider, candidate.getTitle(),
                candidate.getAuthors(), book.getTitle(), book.getAuthors(), score);
        return false;
    }

    private static boolean sameIsbn(BookMetadata book, BookMetadata candidate) {
        String isbn13 = digits(book.getIsbn13());
        String isbn10 = digits(book.getIsbn10());
        String other13 = digits(candidate.getIsbn13());
        String other10 = digits(candidate.getIsbn10());
        return (isbn13 != null && isbn13.equals(other13)) || (isbn10 != null && isbn10.equals(other10));
    }

    /** The library already holds this provider's ID for the book: the match was confirmed before. */
    private static boolean sameProviderId(BookMetadata book, BookMetadata candidate) {
        for (Function<BookMetadata, String> id : PROVIDER_IDS) {
            String stored = id.apply(book);
            if (stored != null && !stored.isBlank() && Objects.equals(stored.trim(), trim(id.apply(candidate)))) {
                return true;
            }
        }
        return false;
    }

    private static String digits(String isbn) {
        if (isbn == null) {
            return null;
        }
        String cleaned = isbn.replaceAll("[^0-9Xx]", "").toUpperCase(Locale.ROOT);
        return cleaned.length() == 10 || cleaned.length() == 13 ? cleaned : null;
    }

    private static String trim(String value) {
        return value == null ? null : value.trim();
    }
}
