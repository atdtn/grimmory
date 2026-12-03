package org.booklore.service.metadata.parser;

import lombok.extern.slf4j.Slf4j;
import org.booklore.model.dto.Book;
import org.booklore.model.dto.BookMetadata;

import java.util.function.Function;

/**
 * Refresh shortcut: a book that already has this provider's ID is loaded by
 * that ID, one request instead of a search. Checked 2026-12-03 on five books per
 * provider: the detail page gives the same fields as the search result, except
 * Fantasy Worlds' numeric "genre:N" categories.
 */
@Slf4j
final class StoredIdLookup {

    private StoredIdLookup() {
    }

    /** The book by its stored ID, or {@code null} when there is none or it cannot be loaded. */
    static BookMetadata load(Book book, Function<BookMetadata, String> storedId,
                             Function<String, BookMetadata> loader, String provider) {
        if (book == null || book.getMetadata() == null) {
            return null;
        }
        String id = storedId.apply(book.getMetadata());
        if (id == null || id.isBlank()) {
            return null;
        }
        BookMetadata metadata = loader.apply(id.trim());
        if (metadata == null) {
            log.warn("{}: stored ID {} could not be loaded, searching instead", provider, id);
            return null;
        }
        log.info("{}: loaded stored ID {}", provider, id);
        return metadata;
    }
}
