package org.booklore.service.metadata.match;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;

class TransliterationTest {

    /** Pairs seen in grimmory.log: library author or title → Goodreads spelling. */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "Завойчинская | Zavojchinskaja",
            "Завойчинская | Zavoychinskaya",
            "Завойчинская | Zavojchinskaya",
            "Курилкин Матвей | Kurilkin Matvej",
            "Мазуркевич Наталья | Mazurkevich Natal'ia",
            "Наталья | Natalija",
            "Вудворт | Vudvort",
            "Ефиминюк | Efiminyuk",
            "Геярова Ная | Geyarova Naya",
            "Ляпина | Lyapina",
            "Черникова | Chernikova",
            "Суржевская | Surzhevskaya",
            "Королевская кровь | Korolevskaia krov",
            "Как избавиться от наследства | Kak izbavitsia ot nasledstva",
            "Мой снежный князь | Moy snezhnyy knyaz",
            "Гарпия в Академии | Garpiya v Akademii",
    })
    void foldsRomanizationVariants(String cyrillic, String latin) {
        assertThat(Transliteration.latinKey(cyrillic)).isEqualTo(Transliteration.latinKey(latin));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "Иванова | Герасимова",
            "Blinova | Chernikova",
    })
    void keepsDifferentNamesApart(String left, String right) {
        assertThat(Transliteration.latinKey(left)).isNotEqualTo(Transliteration.latinKey(right));
    }

    @org.junit.jupiter.api.Test
    void dropsAccentsAndPunctuation() {
        assertThat(Transliteration.latinKey("Philippe Hériat")).isEqualTo("philipe heryat");
        assertThat(Transliteration.latinKey("  ")).isEmpty();
        assertThat(Transliteration.latinKey(null)).isEmpty();
    }
}
