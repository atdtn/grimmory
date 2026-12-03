package org.booklore.service.metadata.parser;

import org.booklore.model.dto.BookMetadata;
import org.booklore.model.dto.request.FetchMetadataRequest;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/** Candidates are autocomplete entries seen on goodreads.com on 2026-12-02/03. */
class GoodreadsCandidateSelectorTest {

    private static FetchMetadataRequest request(String title, String author) {
        return FetchMetadataRequest.builder().title(title).author(author).build();
    }

    private static GoodreadsCandidateSelector.Candidate candidate(String id, String work, String title, String author) {
        return new GoodreadsCandidateSelector.Candidate(id, work, title, author, 10);
    }

    @Test
    void picksTheBookOfTheRequestedAuthorAmongSimilarTitles() {
        List<String> ids = GoodreadsCandidateSelector.pick(request("Тайна", "Надежда Кузьмина"), List.of(
                candidate("43086508", "w1", "Коледна тайна", "Karen Swan"),
                candidate("20887359", "w2", "Путь Шамана. Тайна Темного леса. (Мир Барлионы #3)", "Vasily Mahanenko"),
                candidate("13416219", "w3", "Наследница драконов. Тайна (Наследница драконов, #1)", "Надежда Кузьмина")),
                Set.of(), 3);

        assertThat(ids).containsExactly("13416219");
    }

    @Test
    void seriesPositionInTheTitleFindsTheNumberedBook() {
        List<String> ids = GoodreadsCandidateSelector.pick(request("Песнь златовласой сирены 2", "Франциска Вудворт"), List.of(
                candidate("39690052", "w1", "Песнь златовласой сирены. Жар огня", "Франциска Вудворт"),
                candidate("34937615", "w2", "Дыхание ветра (Песнь златовласой сирены, #2)", "Франциска Вудворт")),
                Set.of(), 3);

        assertThat(ids.getFirst()).isEqualTo("34937615");
    }

    @Test
    void sameTitleByAnotherAuthorIsSkipped() {
        List<String> ids = GoodreadsCandidateSelector.pick(request("Сумеречный мир", "Ольга Гусейнова"), List.of(
                candidate("29658163", "w1", "Сумеречный мир", "Ольга Гусейнова"),
                candidate("53049399", "w2", "Сумеречный мир", "Сьюзен МакКлайн")),
                Set.of(), 3);

        assertThat(ids).containsExactly("29658163");
    }

    @Test
    void editionsOfOneWorkCollapseAndTheSameScriptWins() {
        List<String> ids = GoodreadsCandidateSelector.pick(request("Гарпия в Академии", "Маргарита Блинова"), List.of(
                candidate("1", "work-7", "Garpiya v Akademii", "Blinova Margarita"),
                candidate("2", "work-7", "Гарпия в Академии", "Маргарита Блинова")),
                Set.of(), 3);

        assertThat(ids).containsExactly("2");
    }

    @Test
    void excludedIdsAreNotPickedAgain() {
        List<String> ids = GoodreadsCandidateSelector.pick(request("Сумеречный мир", "Ольга Гусейнова"), List.of(
                candidate("29658163", "w1", "Сумеречный мир", "Ольга Гусейнова")),
                Set.of("29658163"), 3);

        assertThat(ids).isEmpty();
    }

    @Test
    void searchQueriesAddTheSurnameAfterTheTitleForms() {
        assertThat(GoodreadsCandidateSelector.searchQueries("Тайна", "Надежда Кузьмина"))
                .containsExactly("Тайна", "Тайна Кузьмина");
        assertThat(GoodreadsCandidateSelector.searchQueries("Университет Междумирья 2. Не спрашивай, зачем я здесь",
                "Пальмира Керлис")).containsExactly(
                "Университет Междумирья 2. Не спрашивай, зачем я здесь",
                "Университет Междумирья. Не спрашивай, зачем я здесь",
                "Не спрашивай, зачем я здесь",
                "Университет Междумирья 2. Не спрашивай, зачем я здесь Керлис",
                "Не спрашивай, зачем я здесь Керлис");
    }

    @Test
    void subtitleIsJoinedBackWhenTheRequestHasIt() {
        BookMetadata metadata = BookMetadata.builder()
                .title("Жена на замену").subtitle("Мой Огненный лорд").authors(List.of("Наталья Мамлеева")).build();

        GoodreadsCandidateSelector.restoreFullTitle(request("Жена на замену. Мой огненный лорд", "Наталья Мамлеева"), metadata);

        assertThat(metadata.getTitle()).isEqualTo("Жена на замену: Мой Огненный лорд");
        assertThat(metadata.getSubtitle()).isNull();
    }

    @Test
    void subtitleStaysWhenTheRequestIsOnlyTheMainTitle() {
        BookMetadata metadata = BookMetadata.builder()
                .title("Мастер и Маргарита").subtitle("авторский сборник").authors(List.of("Михаил Булгаков")).build();

        GoodreadsCandidateSelector.restoreFullTitle(request("Мастер и Маргарита", "Михаил Булгаков"), metadata);

        assertThat(metadata.getTitle()).isEqualTo("Мастер и Маргарита");
        assertThat(metadata.getSubtitle()).isEqualTo("авторский сборник");
    }

    @Test
    void hydratedCompilationIsDropped() {
        BookMetadata compilation = BookMetadata.builder()
                .title("Мастер и Маргарита").subtitle("авторский сборник").authors(List.of("Михаил Булгаков")).build();
        BookMetadata novel = BookMetadata.builder()
                .title("Мастер и Маргарита").authors(List.of("Mikhail Bulgakov")).build();

        assertThat(GoodreadsCandidateSelector.acceptHydrated(request("Мастер и Маргарита", "Михаил Булгаков"), compilation))
                .isFalse();
        assertThat(GoodreadsCandidateSelector.acceptHydrated(request("Мастер и Маргарита", "Михаил Булгаков"), novel))
                .isTrue();
    }
}
