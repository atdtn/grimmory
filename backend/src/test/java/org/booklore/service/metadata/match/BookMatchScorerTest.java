package org.booklore.service.metadata.match;

import org.booklore.model.dto.BookMetadata;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class BookMatchScorerTest {

    @Test
    void sameBookWrittenDifferentlyScoresFull() {
        assertThat(BookMatchScorer.score("Королева согласна (СИ)", "Маргарита Ардо",
                "Наши против 2. Королева согласна", List.of("Маргарита Ардо")).total()).isCloseTo(1.0, within(1e-9));
        assertThat(BookMatchScorer.score("Капкан для саламандры", "Маргарита Александровна Гришаева",
                "Капкан для саламандры", List.of("Маргарита Гришаева")).total()).isCloseTo(1.0, within(1e-9));
    }

    @Test
    void surnameDecidesTheAuthorNotTheFirstName() {
        assertThat(BookMatchScorer.authorScore("Галина Герасимова", List.of("Галина Иванова"))).isZero();
        assertThat(BookMatchScorer.authorScore("Галина Васильевна Герасимова", List.of("Герасимова Галина")))
                .isEqualTo(1.0);
    }

    @Test
    void wrongAuthorCapsTheTotal() {
        BookMatchScorer.MatchScore score = BookMatchScorer.score("Время любить", "Марина Александрова",
                "Время любить", List.of("Philippe Hériat"));

        assertThat(score.title()).isEqualTo(1.0);
        assertThat(score.author()).isZero();
        assertThat(score.total()).isLessThanOrEqualTo(BookMatchScorer.WRONG_AUTHOR_CAP);
    }

    @Test
    void latinAuthorOnGoodreadsMatchesCyrillicLibraryAuthor() {
        assertThat(BookMatchScorer.authorScore("Милена Завойчинская", List.of("Zavojchinskaja M.V."))).isEqualTo(1.0);
        assertThat(BookMatchScorer.authorScore("Милена Завойчинская", List.of("Milena Zavojchinskaya"))).isEqualTo(1.0);
        assertThat(BookMatchScorer.authorScore("Франциска Вудворт", List.of("Vudvort F."))).isEqualTo(1.0);
        assertThat(BookMatchScorer.authorScore("Максим Керн", List.of("Kern Maksim Aleksandrovich"))).isEqualTo(1.0);
    }

    @Test
    void inflectedSurnameStillMatches() {
        assertThat(BookMatchScorer.authorScore("Маргарита Гришаева", List.of("Маргариты Гришаевой"))).isEqualTo(1.0);
    }

    @Test
    void everySearchedCoauthorCounts() {
        assertThat(BookMatchScorer.authorScore("Илья Ильф, Евгений Петров", List.of("Илья Ильф", "Евгений Петров")))
                .isEqualTo(1.0);
        assertThat(BookMatchScorer.authorScore("Илья Ильф, Евгений Петров", List.of("Илья Ильф"))).isEqualTo(0.5);
        assertThat(BookMatchScorer.authorScore("Ольга Гусейнова",
                List.of("Гусейнова Ольга Вадимовна", "Медведева Алена Викторовна"))).isEqualTo(1.0);
    }

    @Test
    void surnameIsFirstWhenTheNameEndsWithPatronymic() {
        assertThat(BookMatchScorer.surnameKey("Гусейнова Ольга Вадимовна"))
                .isEqualTo(Transliteration.latinKey("Гусейнова"));
        assertThat(BookMatchScorer.surnameKey("Маргарита Александровна Гришаева"))
                .isEqualTo(Transliteration.latinKey("Гришаева"));
        assertThat(BookMatchScorer.surnameKey("Вильхельма")).isEqualTo(Transliteration.latinKey("Вильхельма"));
    }

    @Test
    void extraWordsLowerTheTitleScore() {
        double exact = BookMatchScorer.titleScore("Дюна", "Дюна");
        double longer = BookMatchScorer.titleScore("Дюна", "Дети Дюны");

        assertThat(exact).isEqualTo(1.0);
        assertThat(longer).isLessThan(0.7);
        assertThat(BookMatchScorer.titleScore("Старые дороги", "Дальняя дорога, старая любовь")).isLessThan(0.7);
    }

    @Test
    void romanizedTitleOfTheSameBookScoresHigh() {
        assertThat(BookMatchScorer.titleScore("Гарпия в Академии", "Garpiya v Akademii")).isEqualTo(1.0);
    }

    @Test
    void compilationsArePenalisedUnlessSearchedFor() {
        BookMatchScorer.MatchScore novel = BookMatchScorer.score("Мастер и Маргарита", "Михаил Булгаков",
                "Мастер и Маргарита", List.of("Mikhail Bulgakov"));
        BookMatchScorer.MatchScore compilation = BookMatchScorer.score("Мастер и Маргарита", "Михаил Булгаков",
                "Мастер и Маргарита: авторский сборник", List.of("Михаил Булгаков"));

        assertThat(compilation.compilation()).isTrue();
        assertThat(compilation.total()).isLessThan(novel.total());
        assertThat(BookMatchScorer.score("Конгрегация. Книги 1-8", "Надежда Александровна Попова",
                "Конгрегация. Книги 1-8", List.of("Надежда Попова")).compilation()).isFalse();
    }

    @Test
    void recognisesCompilationsSeenOnTheSites() {
        assertThat(BookMatchScorer.isCompilation("Мастер и Маргарита / Собачье сердце")).isTrue();
        assertThat(BookMatchScorer.isCompilation("Дюна. Первая трилогия")).isTrue();
        assertThat(BookMatchScorer.isCompilation("Дюна: Графічний роман")).isTrue();
        assertThat(BookMatchScorer.isCompilation("The Hobbit, Part One")).isTrue();
        assertThat(BookMatchScorer.isCompilation("Единственный дракон. Книги 1 и 2")).isTrue();
        assertThat(BookMatchScorer.isCompilation("Избранница дракона")).isFalse();
        assertThat(BookMatchScorer.isCompilation("Математик. Закон Мерфи")).isFalse();
    }

    @Test
    void unknownAuthorScoresByTitleOnly() {
        BookMatchScorer.MatchScore score = BookMatchScorer.score("Ведьма", null, "Ведьма", List.of("Unknown Author"));

        assertThat(score.authorKnown()).isFalse();
        assertThat(score.total()).isEqualTo(1.0);
    }

    @Test
    void publisherSeriesAndTranslationInBracketsAreIgnored() {
        assertThat(BookMatchScorer.titleScore("Капкан для саламандры",
                "Капкан для саламандры (Фэнтези-хиты. Лучшие истории жанра)")).isEqualTo(1.0);
        assertThat(BookMatchScorer.titleScore("В военную академию требуется",
                "В военную академию требуется [In the Military Academy Is Required]")).isEqualTo(1.0);
        assertThat(BookMatchScorer.titleScore("Здравствуйте, я ваша ведьма!",
                "Эльф ведьме не товарищ (Здравствуйте, я ваша ведьма! Book 2)")).isLessThan(0.5);
    }

    @Test
    void seriesNameWithPositionNamesTheSeriesEntry() {
        BookMetadata candidate = BookMetadata.builder()
                .title("Дыхание ветра")
                .authors(List.of("Франциска Вудворт"))
                .seriesName("Песнь златовласой сирены")
                .seriesNumber(2f)
                .build();

        assertThat(BookMatchScorer.score("Песнь златовласой сирены 2", "Франциска Вудворт", candidate).total())
                .isCloseTo(1.0, within(1e-9));
        assertThat(BookMatchScorer.score("Песнь златовласой сирены 3", "Франциска Вудворт", candidate).total())
                .isLessThan(BookMatchScorer.ACCEPT_THRESHOLD);
    }

    @Test
    void sameAuthorsCompilationStaysBelowThreshold() {
        assertThat(BookMatchScorer.score("Чужой мир", "Оксана Гринберга",
                "Чужой мир. Дилогия", List.of("Оксана Гринберга")).total())
                .isLessThan(BookMatchScorer.ACCEPT_THRESHOLD);
    }

    @Test
    void exactTitleRanksAboveAnotherBookOfTheSeries() {
        double exact = BookMatchScorer.score("Факультет закрытых знаний", "Маргарита Блинова",
                "Факультет закрытых знаний", List.of("Маргарита Блинова")).total();
        double sibling = BookMatchScorer.score("Факультет закрытых знаний", "Маргарита Блинова",
                "Факультет закрытых знаний. Команда «мечты»", List.of("Маргарита Блинова")).total();

        assertThat(exact).isGreaterThan(sibling);
    }

    @Test
    void shortWordsAloneDoNotMakeTitlesSimilar() {
        // Goodreads ISBN 978-5-... for "По лезвию страсти" landed on another book of the author.
        assertThat(BookMatchScorer.score("По лезвию страсти", "Ясмина Сапфир",
                "Химера по вызову", List.of("Ясмина Сапфир")).total()).isLessThan(BookMatchScorer.ACCEPT_THRESHOLD);
    }

    @Test
    void withoutAuthorOnlyTheSameTitleIsAccepted() {
        assertThat(BookMatchScorer.score("Грань теней", null, "За гранью теней", List.of("Parvana Saba")).total())
                .isLessThan(BookMatchScorer.ACCEPT_THRESHOLD);
        assertThat(BookMatchScorer.score("Нечаянная невеста", null,
                "Akademija mertvykh dush. Nechajannaja nevesta", List.of("Starr Matilda")).total())
                .isGreaterThanOrEqualTo(BookMatchScorer.ACCEPT_THRESHOLD);
    }

    @Test
    void anotherBookOfTheAuthorSharingOneWordIsRejected() {
        // Goodreads, 2026-12-03: third autocomplete entry for "Здравствуйте, я ваша ведьма!".
        assertThat(BookMatchScorer.score("Здравствуйте, я ваша ведьма!", "Татьяна Андрианова",
                "Эльф ведьме не товарищ (Здравствуйте, я ваша ведьма! Book 2)", List.of("Татьяна Андрианова")).total())
                .isLessThan(BookMatchScorer.ACCEPT_THRESHOLD);
    }
}
