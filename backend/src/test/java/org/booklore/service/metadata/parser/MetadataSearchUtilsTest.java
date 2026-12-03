package org.booklore.service.metadata.parser;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class MetadataSearchUtilsTest {

    @Test
    void authorVariantsDropPatronymicInBothNameOrders() {
        assertThat(MetadataSearchUtils.authorVariants("Галина Васильевна Герасимова"))
                .contains("Галина Васильевна Герасимова", "Галина Герасимова", "Герасимова");

        assertThat(MetadataSearchUtils.authorVariants("Герасимова Галина Васильевна"))
                .contains("Герасимова Галина Васильевна", "Герасимова Галина", "Герасимова");
    }

    @Test
    void authorVariantsNeverSearchTheFirstNameOrPatronymicAlone() {
        assertThat(MetadataSearchUtils.authorVariants("Галина Васильевна Герасимова"))
                .doesNotContain("Галина", "Васильевна", "Галина Васильевна");
        assertThat(MetadataSearchUtils.authorVariants("Герасимова Галина Васильевна"))
                .doesNotContain("Галина", "Васильевна", "Герасимова Васильевна");
        assertThat(MetadataSearchUtils.authorVariants("Ольга Пашнина")).containsExactly("Ольга Пашнина", "Пашнина");
    }

    @Test
    void titleMatchingRespectsWordOrderAndProximity() {
        assertThat(MetadataSearchUtils.matchesText("Ветер и крылья. Старые дороги", "Старые дороги"))
                .isTrue();
        assertThat(MetadataSearchUtils.matchesText("Капитул Дюны", "Дюна"))
                .isTrue();
        assertThat(MetadataSearchUtils.matchesText("Дальняя дорога, старая любовь", "Старые дороги"))
                .isFalse();
        assertThat(MetadataSearchUtils.matchesText("По дорогам старого королевства", "Старые дороги"))
                .isFalse();
    }

    @Test
    void cleanTitleRemovesSelfPublishedMarkers() {
        assertThat(MetadataSearchUtils.cleanTitle("Королева согласна (СИ)")).isEqualTo("Королева согласна");
        assertThat(MetadataSearchUtils.cleanTitle("Чужие крылья [СИ]")).isEqualTo("Чужие крылья");
        assertThat(MetadataSearchUtils.cleanTitle("Чужие крылья [си]")).isEqualTo("Чужие крылья");
        assertThat(MetadataSearchUtils.cleanTitle("Сила (Сила)")).isEqualTo("Сила (Сила)");
        assertThat(MetadataSearchUtils.cleanTitle("Сингулярность")).isEqualTo("Сингулярность");
        assertThat(MetadataSearchUtils.cleanTitle(" (СИ) ")).isNull();
    }

    @Test
    void titleSearchVariantsDropMarkersVolumeNumbersAndSeriesPrefix() {
        assertThat(MetadataSearchUtils.titleSearchVariants("Королева согласна (СИ)"))
                .containsExactly("Королева согласна");
        assertThat(MetadataSearchUtils.titleSearchVariants("Университет Междумирья 2. Не спрашивай, зачем я здесь"))
                .containsExactly("Университет Междумирья 2. Не спрашивай, зачем я здесь",
                        "Университет Междумирья. Не спрашивай, зачем я здесь",
                        "Не спрашивай, зачем я здесь");
        assertThat(MetadataSearchUtils.titleSearchVariants("Империя Тигвердов. Память пепла"))
                .containsExactly("Империя Тигвердов. Память пепла", "Память пепла");
        assertThat(MetadataSearchUtils.titleSearchVariants("Город драконов. Книга третья"))
                .containsExactly("Город драконов. Книга третья");
        assertThat(MetadataSearchUtils.titleSearchVariants(" (СИ) ")).isEmpty();
    }

    @Test
    void titleMatchesSameBookWrittenDifferently() {
        // self-published marker
        assertThat(MetadataSearchUtils.titleMatches("Королева согласна", "Королева согласна (СИ)", false)).isTrue();
        // series prefix on either side
        assertThat(MetadataSearchUtils.titleMatches("Память пепла", "Империя Тигвердов. Память пепла", false)).isTrue();
        assertThat(MetadataSearchUtils.titleMatches("Наши против 2. Королева согласна", "Королева согласна (СИ)", false)).isTrue();
        // leading position in a series
        assertThat(MetadataSearchUtils.titleMatches("2,5. Невеста идет в наследство", "Невеста идет в наследство", false)).isTrue();
        // volume number before the series separator
        assertThat(MetadataSearchUtils.titleMatches("Университет Междумирья. Не спрашивай, зачем я здесь",
                "Университет Междумирья 2. Не спрашивай, зачем я здесь", false)).isTrue();
        // alternative title order
        assertThat(MetadataSearchUtils.titleMatches("Пикантная особенность, или Ревизор в академии",
                "Ревизор в Академии, или Пикантная особенность", false)).isTrue();
        // subtitle only with fuzzy matching
        assertThat(MetadataSearchUtils.titleMatches("Чужие крылья. Академия при Храме всех богов",
                "Чужие крылья [СИ]", true)).isTrue();
    }

    @Test
    void titleMatchesRejectsOtherBooks() {
        assertThat(MetadataSearchUtils.titleMatches("Чужие крылья. Академия при Храме всех богов",
                "Чужие крылья [СИ]", false)).isFalse();
        assertThat(MetadataSearchUtils.titleMatches("Песнь златовласой сирены. Дыхание ветра",
                "Песнь златовласой сирены 2", true)).isFalse();
        assertThat(MetadataSearchUtils.titleMatches("Магическая академия. Книга третья",
                "Город драконов. Книга третья", true)).isFalse();
        assertThat(MetadataSearchUtils.titleMatches("Анастасия. Ветер перемен",
                "Другой мир. Ветер странствий", false)).isFalse();
        assertThat(MetadataSearchUtils.titleMatches("Империя Тигвердов", "Империя Тигвердов. Память пепла", false))
                .isFalse();
        assertThat(MetadataSearchUtils.titleMatches(null, "Дюна", true)).isFalse();
        // collected-works volume is another edition, not a series entry
        assertThat(MetadataSearchUtils.titleMatches("Том 9. Мастер и Маргарита", "Мастер и Маргарита", false))
                .isFalse();
    }

    @Test
    void isbnVariantsKeepRawAndNormalizedForms() {
        assertThat(MetadataSearchUtils.isbnVariants("978-5-9922-3373-5"))
                .containsExactly("978-5-9922-3373-5", "9785992233735");
        assertThat(MetadataSearchUtils.isbnVariants("9785992233735"))
                .containsExactly("9785992233735");
    }

    @org.junit.jupiter.api.Test
    void isValidIsbnChecksCheckDigit() {
        assertThat(MetadataSearchUtils.isValidIsbn("9780393341768")).isTrue();
        assertThat(MetadataSearchUtils.isValidIsbn("978-0-393-34176-8")).isTrue();
        assertThat(MetadataSearchUtils.isValidIsbn("0393341763")).isTrue();
        assertThat(MetadataSearchUtils.isValidIsbn("9780393341760")).isFalse();
        assertThat(MetadataSearchUtils.isValidIsbn("12345")).isFalse();
        assertThat(MetadataSearchUtils.isValidIsbn(null)).isFalse();
        // Cut from 978517091xxxx in the library; the check digit alone cannot tell.
        assertThat(MetadataSearchUtils.isValidIsbn("9785170918")).isTrue();
    }
}
