package org.booklore.service.metadata.match;

import java.text.Normalizer;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Reduces Cyrillic and Latin spellings of the same name to one comparison key.
 *
 * <p>Catalogues romanize Russian names in different ways: Goodreads has
 * "Zavojchinskaja M.V.", "Zavoychinskaya M." and "Milena Zavojchinskaya" for
 * «Милена Завойчинская», and "Mazurkevich Natal'ia" for «Наталья Мазуркевич».
 * The key is not a transliteration to show to anyone: it only folds the
 * variants seen in practice (й → j/y/i, я → ja/ya/ia, х → kh/h, ий → iy/ij/y,
 * apostrophes for ь, doubled letters) onto the same string.</p>
 */
public final class Transliteration {

    private static final Map<Character, String> CYRILLIC = Map.ofEntries(
            Map.entry('а', "a"), Map.entry('б', "b"), Map.entry('в', "v"), Map.entry('г', "g"),
            Map.entry('д', "d"), Map.entry('е', "e"), Map.entry('ё', "e"), Map.entry('ж', "zh"),
            Map.entry('з', "z"), Map.entry('и', "i"), Map.entry('й', "y"), Map.entry('к', "k"),
            Map.entry('л', "l"), Map.entry('м', "m"), Map.entry('н', "n"), Map.entry('о', "o"),
            Map.entry('п', "p"), Map.entry('р', "r"), Map.entry('с', "s"), Map.entry('т', "t"),
            Map.entry('у', "u"), Map.entry('ф', "f"), Map.entry('х', "kh"), Map.entry('ц', "ts"),
            Map.entry('ч', "ch"), Map.entry('ш', "sh"), Map.entry('щ', "shch"), Map.entry('ъ', ""),
            Map.entry('ы', "y"), Map.entry('ь', ""), Map.entry('э', "e"), Map.entry('ю', "yu"),
            Map.entry('я', "ya"), Map.entry('і', "i"), Map.entry('ї', "yi"), Map.entry('є', "ye"),
            Map.entry('ґ', "g"));

    private static final Pattern APOSTROPHES = Pattern.compile("['’ʼ`´]");
    private static final Pattern MARKS = Pattern.compile("\\p{M}+");
    private static final Pattern NON_ALNUM = Pattern.compile("[^a-z0-9]+");
    private static final Pattern WORD_END_Y = Pattern.compile("(?:iy|yy|ij|yi|ii)(?= |$)");
    private static final Pattern DOUBLE_LETTER = Pattern.compile("([a-z])\\1+");

    private Transliteration() {
    }

    /** Comparison key: lower-case Latin letters and digits separated by single spaces. */
    public static String latinKey(String value) {
        if (value == null || value.isBlank()) {
            return "";
        }
        String lower = APOSTROPHES.matcher(value.toLowerCase(Locale.ROOT)).replaceAll("");
        StringBuilder latin = new StringBuilder(lower.length() + 8);
        for (int i = 0; i < lower.length(); i++) {
            char character = lower.charAt(i);
            String mapped = CYRILLIC.get(character);
            latin.append(mapped != null ? mapped : String.valueOf(character));
        }
        String key = MARKS.matcher(Normalizer.normalize(latin, Normalizer.Form.NFD)).replaceAll("");
        key = NON_ALNUM.matcher(key).replaceAll(" ").trim();
        key = key.replace("shch", "sh")
                .replace("kh", "h")
                .replace("tz", "ts")
                .replace("x", "ks")
                .replace("w", "v")
                .replace('j', 'y');
        key = WORD_END_Y.matcher(key).replaceAll("y");
        key = key.replace("iya", "ya")
                .replace("ia", "ya")
                .replace("iu", "yu")
                .replace("ye", "e");
        return DOUBLE_LETTER.matcher(key).replaceAll("$1");
    }
}
