package org.booklore.service.metadata.match;

import org.booklore.model.dto.BookMetadata;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Titles and authors are results seen on the sites for the metadata-eval books. */
class MatchRankingTest {

    private static BookMetadata book(String id, String title, String... authors) {
        return BookMetadata.builder().litresId(id).title(title).authors(List.of(authors)).build();
    }

    private static List<String> ids(List<BookMetadata> results) {
        return results.stream().map(BookMetadata::getLitresId).toList();
    }

    @Test
    void booksOfOtherAuthorsWithTheSameFirstNameAreDropped() {
        // LitRes, "Практика" by Наталья Самсонова.
        List<BookMetadata> results = List.of(
                book("65924658", "Практика перевода в комментариях и заданиях. Английский → Русский",
                        "Наталья Козыкина", "Ольга Флешлер"),
                book("71233615", "Практика заботы. Ритуал, благополучие и старение в сельской Японии",
                        "Джон У. Трафаган", "Наталия Спиридонова"));

        assertThat(MatchRanking.rank(results, "Практика", "Наталья Самсонова")).isEmpty();
    }

    @Test
    void exactTitleWinsOverAnotherBookOfTheSeries() {
        // LitRes, "Факультет закрытых знаний": the site lists book 2 first.
        List<BookMetadata> results = List.of(
                book("39474691", "Факультет закрытых знаний. Команда «мечты»", "Маргарита Блинова"),
                book("28744061", "Факультет закрытых знаний", "Маргарита Блинова"));

        assertThat(ids(MatchRanking.rank(results, "Факультет закрытых знаний", "Маргарита Блинова")))
                .containsExactly("28744061");
    }

    @Test
    void partialTitlesRemainWhenThereIsNoExactOne() {
        // LitRes, "Чужие крылья [СИ]".
        List<BookMetadata> results = List.of(
                book("70019272", "Чужие крылья. Академия при Храме всех богов", "Мстислава Чёрная"));

        assertThat(ids(MatchRanking.rank(results, "Чужие крылья [СИ]", "Мстислава Чёрная")))
                .containsExactly("70019272");
    }

    @Test
    void previewOfUploaderCardsJudgesOnlyTheTitle() {
        // Litnet cards name the uploader; the author is checked after hydration.
        List<BookMetadata> cards = List.of(
                book("441249", "Тринадцатая невеста, или попаданка на драконью голову.", "Милен Маквил"),
                book("429153", "Тринадцатая невеста демона", "Татьяна Коб"));

        assertThat(MatchRanking.rankPreview(cards, "Тринадцатая невеста", "Милена Завойчинская", false)).hasSize(2);
        assertThat(MatchRanking.rank(cards, "Тринадцатая невеста", "Милена Завойчинская")).isEmpty();
    }

    @Test
    void authorOnlySearchKeepsThatAuthorsBooks() {
        List<BookMetadata> results = List.of(
                book("1", "Сумеречный мир", "Ольга Гусейнова"),
                book("2", "Сумеречный мир", "Сьюзен МакКлайн"));

        assertThat(ids(MatchRanking.rank(results, null, "Ольга Гусейнова"))).containsExactly("1");
    }
}
