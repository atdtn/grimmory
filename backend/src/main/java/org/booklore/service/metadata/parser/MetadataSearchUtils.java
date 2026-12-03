package org.booklore.service.metadata.parser;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Search-term helpers shared by the Russian metadata providers.
 */
public final class MetadataSearchUtils {

    private MetadataSearchUtils() {
    }

    /**
     * Returns search-friendly variants of an author name. Sites commonly omit
     * patronymics, so "Галина Васильевна Герасимова" is also searched as
     * "Галина Герасимова". Reversed forms ("Герасимова Галина Васильевна")
     * are covered too. The surname alone is the last variant; the first name
     * alone is never one: it finds every author with that name.
     */
    public static List<String> authorVariants(String author) {
        if (author == null || author.isBlank()) {
            return List.of();
        }
        String normalized = author.replace(',', ' ').trim().replaceAll("\\s+", " ");
        String[] tokens = normalized.split(" ");
        Set<String> variants = new LinkedHashSet<>();
        variants.add(normalized);

        if (tokens.length >= 2) {
            boolean reversed = org.booklore.service.metadata.match.BookMatchScorer.endsWithPatronymic(tokens);
            String surname = reversed ? tokens[0] : tokens[tokens.length - 1];
            String given = reversed ? tokens[1] : tokens[0];
            variants.add(given + " " + surname);
            if (reversed) {
                variants.add(surname + " " + given);
            }
            variants.add(surname);
        }

        return new ArrayList<>(variants);
    }

    /**
     * Matches a title/author while tolerating Russian inflection, but requires
     * the query words to appear in the same order and close together. This
     * prevents titles such as "Дальняя дорога, старая любовь" from matching
     * the query "Старые дороги".
     */
    public static boolean matchesText(String haystack, String needle) {
        String[] haystackTokens = normalizeText(haystack).split(" ");
        String[] needleTokens = normalizeText(needle).split(" ");
        if (haystackTokens.length == 0 || haystackTokens[0].isBlank()
                || needleTokens.length == 0 || needleTokens[0].isBlank()) {
            return false;
        }

        int haystackIndex = 0;
        int firstMatch = -1;
        int lastMatch = -1;
        for (String needleToken : needleTokens) {
            if (needleToken.isBlank()) {
                continue;
            }
            boolean found = false;
            for (int i = haystackIndex; i < haystackTokens.length; i++) {
                if (tokenMatches(haystackTokens[i], needleToken)) {
                    if (firstMatch < 0) {
                        firstMatch = i;
                    }
                    lastMatch = i;
                    haystackIndex = i + 1;
                    found = true;
                    break;
                }
            }
            if (!found) {
                return false;
            }
        }
        return lastMatch - firstMatch + 1 <= needleTokens.length + 2;
    }

    private static boolean tokenMatches(String haystackToken, String needleToken) {
        if (haystackToken.isBlank() || needleToken.isBlank()) {
            return false;
        }
        int stemLength = needleToken.length() <= 3
                ? needleToken.length()
                : Math.min(4, needleToken.length() - 1);
        return haystackToken.contains(needleToken.substring(0, stemLength));
    }

    /**
     * Removes catalogue markers that are not part of the title, such as the
     * self-published tag "(СИ)" / "[СИ]" used by Russian e-book libraries.
     * Returns {@code null} for a blank result.
     */
    public static String cleanTitle(String title) {
        if (title == null) {
            return null;
        }
        String cleaned = TITLE_MARKER_PATTERN.matcher(title).replaceAll(" ").trim().replaceAll("\\s+", " ");
        return cleaned.isEmpty() ? null : cleaned;
    }

    private static final java.util.regex.Pattern TITLE_MARKER_PATTERN = java.util.regex.Pattern.compile(
            "\\s*[(\\[]\\s*(?:СИ|SI|ЛП|litres|литрес)\\s*[)\\]]",
            java.util.regex.Pattern.CASE_INSENSITIVE | java.util.regex.Pattern.UNICODE_CASE);
    /** "Наши против 2. Королева согласна": the separator between a series prefix and the title. */
    private static final java.util.regex.Pattern TITLE_SEGMENT_SEPARATOR = java.util.regex.Pattern.compile("\\s*[.:]\\s+");
    /** Volume number right before the series separator: "Университет Междумирья 2. …". */
    private static final java.util.regex.Pattern VOLUME_BEFORE_SEPARATOR = java.util.regex.Pattern.compile(
            "\\s+\\d+(?:[.,]\\d+)?(?=\\s*[.:]\\s+)");
    /** Leading position in a series: "2,5. Невеста идет в наследство". */
    private static final java.util.regex.Pattern LEADING_NUMBER = java.util.regex.Pattern.compile(
            "^\\d+(?:[.,]\\d+)?\\s*[.:)]\\s*");
    /** "Ревизор в Академии, или Пикантная особенность". */
    private static final java.util.regex.Pattern OR_SEPARATOR = java.util.regex.Pattern.compile(
            "\\s*,?\\s+или\\s+", java.util.regex.Pattern.CASE_INSENSITIVE | java.util.regex.Pattern.UNICODE_CASE);
    /** "Том 9. …", "Собрание сочинений. …": an edition of collected works. */
    private static final java.util.regex.Pattern COLLECTED_WORKS_PREFIX = java.util.regex.Pattern.compile(
            "^том(?:\\s|$)|собрание сочинений|избранное", java.util.regex.Pattern.UNICODE_CASE);
    /** Segments that say nothing about the book on their own: "Книга третья", "Том 2". */
    private static final java.util.regex.Pattern GENERIC_SEGMENT = java.util.regex.Pattern.compile(
            "^(?:книга|том|часть|выпуск|book|part|volume)(?:\\s+\\S+)?$|^\\d+$",
            java.util.regex.Pattern.CASE_INSENSITIVE | java.util.regex.Pattern.UNICODE_CASE);

    /**
     * Returns the title part after the last series separator, or the whole
     * cleaned title when there is no separator. "Империя Тигвердов. Память
     * пепла" gives "Память пепла".
     */
    public static String lastTitleSegment(String title) {
        String cleaned = cleanTitle(title);
        if (cleaned == null) {
            return "";
        }
        String[] segments = TITLE_SEGMENT_SEPARATOR.split(cleaned);
        return segments[segments.length - 1].trim();
    }

    /**
     * Title forms to search for, most specific first: the cleaned title, the
     * title without a volume number before the series separator, and the part
     * after the series prefix. Library titles often carry these additions while
     * the catalogue does not ("Университет Междумирья 2. Не спрашивай, зачем я
     * здесь" is "Не спрашивай, зачем я здесь" on fb2.top).
     */
    public static List<String> titleSearchVariants(String title) {
        String cleaned = cleanTitle(title);
        if (cleaned == null) {
            return List.of();
        }
        Set<String> variants = new LinkedHashSet<>();
        variants.add(cleaned);
        variants.add(VOLUME_BEFORE_SEPARATOR.matcher(cleaned).replaceAll(""));
        String last = lastTitleSegment(cleaned);
        if (!last.equals(cleaned) && isMeaningfulSegment(last)) {
            variants.add(last);
        }
        return new ArrayList<>(variants);
    }

    /**
     * Decides whether a catalogue title names the same book as the library
     * title. Self-published markers, a leading series position ("2,5."), a
     * volume number before the series separator and a series prefix are
     * ignored; parts joined by "или" may come in either order. With
     * {@code fuzzy} the cleaned titles are also compared with
     * {@link #matchesText}, otherwise they must be equal after normalization.
     */
    public static boolean titleMatches(String candidate, String wanted, boolean fuzzy) {
        String candidateClean = canonicalTitle(candidate);
        String wantedClean = canonicalTitle(wanted);
        if (candidateClean == null || wantedClean == null) {
            return false;
        }
        String candidateKey = normalizeText(candidateClean);
        String wantedKey = normalizeText(wantedClean);
        String candidateNoVolume = normalizeText(VOLUME_BEFORE_SEPARATOR.matcher(candidateClean).replaceAll(""));
        String wantedNoVolume = normalizeText(VOLUME_BEFORE_SEPARATOR.matcher(wantedClean).replaceAll(""));
        if (candidateKey.equals(wantedKey) || candidateNoVolume.equals(wantedNoVolume)) {
            return true;
        }
        if (fuzzy && (matchesText(candidateClean, wantedClean) || matchesText(candidateNoVolume, wantedNoVolume))) {
            return true;
        }

        String candidateLast = lastTitleSegment(candidateClean);
        String wantedLast = lastTitleSegment(wantedClean);
        if (hasSeriesPrefix(candidateClean, candidateLast) && normalizeText(candidateLast).equals(wantedKey)) {
            return true;
        }
        if (hasSeriesPrefix(wantedClean, wantedLast) && normalizeText(wantedLast).equals(candidateKey)) {
            return true;
        }
        return sameAlternativeTitles(candidateClean, wantedClean);
    }

    /**
     * True when the text before {@code last} looks like a series name. A
     * collected-works volume ("Том 9. Мастер и Маргарита") is a different
     * edition, not a series entry, and is not treated as a prefix.
     */
    private static boolean hasSeriesPrefix(String title, String last) {
        if (!isMeaningfulSegment(last) || title.length() <= last.length()) {
            return false;
        }
        String prefix = normalizeText(title.substring(0, title.length() - last.length()));
        return !prefix.isEmpty() && !COLLECTED_WORKS_PREFIX.matcher(prefix).find();
    }

    private static String canonicalTitle(String title) {
        String cleaned = cleanTitle(title);
        if (cleaned == null) {
            return null;
        }
        String withoutPosition = LEADING_NUMBER.matcher(cleaned).replaceFirst("").trim();
        return withoutPosition.isEmpty() ? null : withoutPosition;
    }

    private static boolean isMeaningfulSegment(String segment) {
        String normalized = normalizeText(segment);
        return normalized.length() >= 3 && !GENERIC_SEGMENT.matcher(normalized).matches();
    }

    private static boolean sameAlternativeTitles(String candidate, String wanted) {
        String[] candidateParts = OR_SEPARATOR.split(candidate);
        String[] wantedParts = OR_SEPARATOR.split(wanted);
        if (candidateParts.length != 2 || wantedParts.length != 2) {
            return false;
        }
        return normalizeText(candidateParts[0]).equals(normalizeText(wantedParts[1]))
                && normalizeText(candidateParts[1]).equals(normalizeText(wantedParts[0]));
    }

    public static String normalizeText(String value) {
        return value == null ? "" : value.toLowerCase(java.util.Locale.ROOT)
                .replace('ё', 'е')
                .replaceAll("[^\\p{L}\\p{N}]+", " ")
                .trim();
    }

    /**
     * Checks the ISBN-10 or ISBN-13 check digit of an ISBN written with or
     * without hyphens. Catches typos and garbage; a 13-digit ISBN cut to ten
     * digits can still pass ("9785170918" is a valid ISBN-10 by its check digit).
     */
    public static boolean isValidIsbn(String isbn) {
        if (isbn == null) {
            return false;
        }
        String digits = isbn.replaceAll("[\\s-]", "").toUpperCase(java.util.Locale.ROOT);
        if (digits.matches("\\d{13}")) {
            int sum = 0;
            for (int i = 0; i < 12; i++) {
                sum += (digits.charAt(i) - '0') * (i % 2 == 0 ? 1 : 3);
            }
            return (10 - sum % 10) % 10 == digits.charAt(12) - '0';
        }
        if (digits.matches("\\d{9}[\\dX]")) {
            int sum = 0;
            for (int i = 0; i < 10; i++) {
                int value = digits.charAt(i) == 'X' ? 10 : digits.charAt(i) - '0';
                sum += value * (10 - i);
            }
            return sum % 11 == 0;
        }
        return false;
    }

    /**
     * Returns raw and normalized ISBN forms. Some catalogues index only the
     * hyphenated form, others only the digit-only form.
     */
    public static List<String> isbnVariants(String isbn) {
        if (isbn == null || isbn.isBlank()) {
            return List.of();
        }
        Set<String> variants = new LinkedHashSet<>();
        variants.add(isbn.trim());
        String cleaned = isbn.replaceAll("[^0-9Xx]", "");
        if (cleaned.endsWith("x")) {
            cleaned = cleaned.substring(0, cleaned.length() - 1) + "X";
        }
        if (!cleaned.isBlank()) {
            variants.add(cleaned);
        }
        return new ArrayList<>(variants);
    }
}
