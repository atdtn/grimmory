package org.booklore.service.metadata.match;

import org.booklore.model.dto.BookMetadata;
import org.booklore.model.enums.MetadataProvider;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class RefreshMatchGuardTest {

    private static BookMetadata book(String title, String... authors) {
        return BookMetadata.builder().title(title).authors(List.of(authors)).build();
    }

    @Test
    void rejectsAnotherBook() {
        // grimmory.log: an ISBN of "Академия в подарок" led Goodreads to an economics textbook.
        BookMetadata candidate = book("Volkswirtschaftslehre: Grundbegriffe der Volkswirtschaftslehre II", "Horst Hanusch");

        assertThat(RefreshMatchGuard.accept(MetadataProvider.GoodReads, book("Академия в подарок", "Лина Алфеева"), candidate))
                .isFalse();
    }

    @Test
    void acceptsTheSameBookWrittenDifferently() {
        assertThat(RefreshMatchGuard.accept(MetadataProvider.Litres, book("Королева согласна (СИ)", "Маргарита Ардо"),
                book("Наши против 2. Королева согласна", "Маргарита Ардо"))).isTrue();
    }

    @Test
    void acceptsMatchingIsbnWhateverTheTitle() {
        BookMetadata library = book("Королева согласна (СИ)", "Маргарита Ардо").toBuilder().isbn13("978-5-17-123456-7").build();
        BookMetadata candidate = book("Queen Agrees", "Margarita Ardo").toBuilder().isbn13("9785171234567").build();

        assertThat(RefreshMatchGuard.accept(MetadataProvider.GoodReads, library, candidate)).isTrue();
    }

    @Test
    void acceptsTheProviderIdStoredForTheBook() {
        BookMetadata library = book("Королева согласна", "Маргарита Ардо").toBuilder().goodreadsId("220909840").build();
        BookMetadata candidate = book("Наши против 2. Королева согласна (Russian Edition)", "Маргарита Ардо")
                .toBuilder().goodreadsId("220909840").build();

        assertThat(RefreshMatchGuard.accept(MetadataProvider.GoodReads, library, candidate)).isTrue();
    }

    @Test
    void acceptsWhenTheBookHasNoTitleToCompare() {
        assertThat(RefreshMatchGuard.accept(MetadataProvider.GoodReads, BookMetadata.builder().build(),
                book("Anything", "Anyone"))).isTrue();
        assertThat(RefreshMatchGuard.accept(MetadataProvider.GoodReads, null, book("Anything", "Anyone"))).isTrue();
    }
}
