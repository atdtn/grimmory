package org.booklore.service.metadata.match;

import org.booklore.model.dto.BookMetadata;
import org.booklore.service.metadata.parser.MetadataSearchUtils;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Scores how likely a catalogue entry is the library book that was searched for.
 *
 * <p>The title counts most; the author decides between books with similar
 * titles. The surname is the key for the author: a matching first name alone
 * ("Галина Герасимова" vs "Галина Иванова") is not a match. Names are compared
 * through {@link Transliteration#latinKey} so that "Zavojchinskaja M.V." matches
 * «Милена Завойчинская». Compilations, comics and summaries are penalised unless
 * the searched title is one itself.</p>
 */
public final class BookMatchScorer {

    /** Weight of the title when the author is known; the author gets the rest. */
    static final double TITLE_WEIGHT = 0.6;
    /** Upper bound of the total when the author is known but does not match. */
    static final double WRONG_AUTHOR_CAP = 0.4;
    /** Multiplier for compilations and derivatives the user did not search for. */
    static final double COMPILATION_FACTOR = 0.5;
    /**
     * Upper bound when the author is unknown and the title matches only in part.
     * Without an author, "За гранью теней" for "Грань теней" is a guess.
     */
    static final double NO_AUTHOR_PARTIAL_CAP = 0.5;
    /**
     * Minimum total for a candidate to be taken as the searched book. Checked
     * 2026-12-03 on metadata-eval (220 labelled candidates) and on 343 Goodreads
     * ISBN results: candidates by another author score at most 0.40, another book
     * of the same author sharing one word ("Эльф ведьме не товарищ" for
     * "Здравствуйте, я ваша ведьма!") 0.60, every correct one at least 0.67.
     * Other books of the same series can score higher and are told apart only by
     * ranking.
     */
    public static final double ACCEPT_THRESHOLD = 0.65;

    /** "(Фэнтези-хиты. Лучшие истории жанра)", "[In the Military Academy Is Required]", "(Russian Edition)". */
    private static final Pattern BRACKETED = Pattern.compile("\\s*[(\\[][^()\\[\\]]*[)\\]]");
    private static final Pattern AUTHOR_SEPARATOR = Pattern.compile("\\s*[,;&]\\s*|\\s+(?:и|and)\\s+");
    private static final Pattern PATRONYMIC = Pattern.compile(
            "(?:вич|вна|ична|инична|вны|вне|ich|ovna|evna|ichna)$");
    private static final Pattern COMPILATION = Pattern.compile(
            // "Избранное" (selected works) only as a whole word: "Избранница дракона" is a novel.
            // "Том 9. Мастер и Маргарита": a volume of collected works.
            "^\\s*том\\s+\\d+\\s*[.:]|\\s/\\s|сборник|собрание сочинений|(?:^|\\s)избранное(?:\\s|$)|трилоги|дилоги|тетралоги|пенталоги"
                    + "|омнибус|книги\\s+\\d+\\s*(?:[-–—]|и)\\s*\\d+|тома?\\s+\\d+\\s*[-–—]\\s*\\d+"
                    + "|графическ\\S* роман|графічн\\S* роман|комикс|аудиоспектакл|краткое содержание|пересказ"
                    + "|box(?:ed)? set|omnibus|collection|#\\d+\\s*[-–—]\\s*\\d+|graphic novel|\\bpart (?:one|two|three|\\d+)\\b"
                    + "|\\bsummary\\b|\\banalysis\\b",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private BookMatchScorer() {
    }

    /**
     * @param total       0..1, the value to rank and to compare with a threshold
     * @param title       0..1
     * @param author      0..1, share of searched authors found among the candidate's authors
     * @param authorKnown whether the search had an author to compare
     * @param compilation whether the candidate looks like a compilation or derivative that was not searched for
     */
    public record MatchScore(double total, double title, double author, boolean authorKnown, boolean compilation) {
        @Override
        public String toString() {
            return String.format(Locale.ROOT, "%.2f (title %.2f, author %s%s)", total, title,
                    authorKnown ? String.format(Locale.ROOT, "%.2f", author) : "-",
                    compilation ? ", compilation" : "");
        }
    }

    /**
     * Scores a parsed catalogue entry. Besides its title and authors, its series
     * is used: "Песнь златовласой сирены 2" is the entry "Дыхание ветра" of the
     * series "Песнь златовласой сирены" at position 2.
     */
    public static MatchScore score(String wantedTitle, String wantedAuthor, BookMetadata candidate) {
        MatchScore byTitle = score(wantedTitle, wantedAuthor, candidate.getTitle(), candidate.getAuthors());
        if (!sameTitle(wantedTitle, candidate.getTitle())
                && namesSeriesEntry(wantedTitle, candidate.getSeriesName(), candidate.getSeriesNumber())) {
            return score(wantedTitle, wantedAuthor, 1.0, true, candidate.getTitle(), candidate.getAuthors());
        }
        return byTitle;
    }

    public static MatchScore score(String wantedTitle, String wantedAuthor,
                                   String candidateTitle, Collection<String> candidateAuthors) {
        return score(wantedTitle, wantedAuthor, titleScore(wantedTitle, candidateTitle),
                sameTitle(wantedTitle, candidateTitle), candidateTitle, candidateAuthors);
    }

    private static MatchScore score(String wantedTitle, String wantedAuthor, double title, boolean sameTitle,
                                    String candidateTitle, Collection<String> candidateAuthors) {
        boolean authorKnown = wantedAuthor != null && !splitAuthors(wantedAuthor).isEmpty();
        double author = authorKnown ? authorScore(wantedAuthor, candidateAuthors) : 0.0;
        boolean compilation = isCompilation(candidateTitle) && !isCompilation(wantedTitle);

        double total;
        if (authorKnown) {
            total = TITLE_WEIGHT * title + (1 - TITLE_WEIGHT) * author;
            if (author == 0.0) {
                total = Math.min(total, WRONG_AUTHOR_CAP);
            }
        } else {
            total = sameTitle ? title : Math.min(title, NO_AUTHOR_PARTIAL_CAP);
        }
        if (compilation) {
            total *= COMPILATION_FACTOR;
        }
        return new MatchScore(total, title, author, authorKnown, compilation);
    }

    /**
     * 1.0 for titles that name the same book by the rules of
     * {@link MetadataSearchUtils#titleMatches}; otherwise the harmonic mean of
     * the share of searched words found in the candidate and the share of
     * candidate words that were searched for, so extra words cost as much as
     * missing ones. Words are compared inflection-tolerantly and across scripts.
     */
    public static double titleScore(String wantedTitle, String candidateTitle) {
        if (isBlank(wantedTitle) || isBlank(candidateTitle)) {
            return 0.0;
        }
        // Catalogues append publisher series, series positions and translations
        // in brackets: "Капкан для саламандры (Фэнтези-хиты. Лучшие истории жанра)",
        // "Эльф ведьме не товарищ (Здравствуйте, я ваша ведьма! Book 2)". They are
        // not part of the title unless the searched title has brackets as well.
        String wantedClean = MetadataSearchUtils.cleanTitle(wantedTitle);
        boolean wantedHasBrackets = wantedClean != null && BRACKETED.matcher(wantedClean).find();
        String candidateBare = BRACKETED.matcher(candidateTitle).replaceAll("").trim();
        if (wantedHasBrackets || candidateBare.isEmpty()) {
            return titleScoreAsWritten(wantedTitle, candidateTitle);
        }
        return titleScoreAsWritten(wantedTitle, candidateBare);
    }

    private static double titleScoreAsWritten(String wantedTitle, String candidateTitle) {
        if (MetadataSearchUtils.titleMatches(candidateTitle, wantedTitle, false)) {
            return 1.0;
        }
        String wantedClean = MetadataSearchUtils.cleanTitle(wantedTitle);
        String candidateClean = MetadataSearchUtils.cleanTitle(candidateTitle);
        if (wantedClean == null || candidateClean == null) {
            return 0.0;
        }
        double best = overlap(wantedClean, candidateClean);
        String candidateLast = MetadataSearchUtils.lastTitleSegment(candidateClean);
        if (!candidateLast.equals(candidateClean)) {
            best = Math.max(best, overlap(wantedClean, candidateLast));
        }
        String wantedLast = MetadataSearchUtils.lastTitleSegment(wantedClean);
        if (!wantedLast.equals(wantedClean)) {
            best = Math.max(best, overlap(wantedLast, candidateClean));
        }
        return best;
    }

    /**
     * Share of the searched authors whose surname appears among the candidate's
     * authors. 0.0 when the candidate has no authors.
     */
    public static double authorScore(String wantedAuthor, Collection<String> candidateAuthors) {
        List<String> wanted = splitAuthors(wantedAuthor);
        if (wanted.isEmpty() || candidateAuthors == null || candidateAuthors.isEmpty()) {
            return 0.0;
        }
        List<String> candidateTokens = new ArrayList<>();
        for (String candidate : candidateAuthors) {
            for (String part : splitAuthors(candidate)) {
                for (String token : Transliteration.latinKey(part).split(" ")) {
                    if (token.length() >= 2) {
                        candidateTokens.add(token);
                    }
                }
            }
        }
        int matched = 0;
        for (String author : wanted) {
            String surname = surnameKey(author);
            if (surname.isEmpty()) {
                continue;
            }
            if (candidateTokens.stream().anyMatch(token -> sameWord(surname, token))) {
                matched++;
            }
        }
        return (double) matched / wanted.size();
    }

    /**
     * True when both titles name the same book by the rules of
     * {@link MetadataSearchUtils#titleMatches}, also across scripts
     * ("Akademija mertvykh dush. Nechajannaja nevesta" for "Нечаянная невеста").
     * Bracketed additions of the candidate are ignored. Unlike {@link #titleScore},
     * similar words are not enough.
     */
    public static boolean sameTitle(String wantedTitle, String candidateTitle) {
        if (isBlank(wantedTitle) || isBlank(candidateTitle)) {
            return false;
        }
        String bare = BRACKETED.matcher(candidateTitle).replaceAll("").trim();
        String candidate = bare.isEmpty() ? candidateTitle : bare;
        if (MetadataSearchUtils.titleMatches(candidate, wantedTitle, false)) {
            return true;
        }
        String wantedKey = Transliteration.latinKey(MetadataSearchUtils.cleanTitle(wantedTitle));
        String candidateKey = Transliteration.latinKey(MetadataSearchUtils.cleanTitle(candidate));
        return !wantedKey.isEmpty() && (wantedKey.equals(candidateKey)
                || wantedKey.equals(Transliteration.latinKey(MetadataSearchUtils.lastTitleSegment(candidate)))
                || candidateKey.equals(Transliteration.latinKey(MetadataSearchUtils.lastTitleSegment(wantedTitle))));
    }

    /** True when the searched title is "series name + position", e.g. "Песнь златовласой сирены 2". */
    static boolean namesSeriesEntry(String wantedTitle, String seriesName, Float seriesNumber) {
        if (isBlank(wantedTitle) || isBlank(seriesName) || seriesNumber == null || seriesNumber <= 0) {
            return false;
        }
        String position = seriesNumber == Math.rint(seriesNumber)
                ? String.valueOf(seriesNumber.intValue())
                : String.valueOf(seriesNumber);
        String wanted = MetadataSearchUtils.normalizeText(MetadataSearchUtils.cleanTitle(wantedTitle));
        return wanted.equals(MetadataSearchUtils.normalizeText(seriesName + " " + position));
    }

    /** Compilations, omnibus editions, comics, summaries and the like. */
    public static boolean isCompilation(String title) {
        return title != null && COMPILATION.matcher(title).find();
    }

    /**
     * The surname of a library author name. "Имя Отчество Фамилия" and
     * "Имя Фамилия" end with it; "Фамилия Имя Отчество" ends with a patronymic
     * and starts with it. A single word is a pen name and is the key itself.
     */
    static String surnameKey(String author) {
        return Transliteration.latinKey(surname(author));
    }

    /**
     * The surname as written: the last word, or the first one when the name
     * ends with a patronymic ("Гусейнова Ольга Вадимовна"). Empty for a blank name.
     */
    public static String surname(String author) {
        String[] tokens = author == null ? new String[0] : author.replace(',', ' ').trim().split("\\s+");
        if (tokens.length == 0 || tokens[0].isBlank()) {
            return "";
        }
        return endsWithPatronymic(tokens) ? tokens[0] : tokens[tokens.length - 1];
    }

    /** "Герасимова Галина Васильевна": three or more words, the last one a patronymic. */
    public static boolean endsWithPatronymic(String[] tokens) {
        return tokens.length >= 3
                && PATRONYMIC.matcher(MetadataSearchUtils.normalizeText(tokens[tokens.length - 1])).find();
    }

    public static List<String> splitAuthors(String author) {
        List<String> authors = new ArrayList<>();
        if (author == null) {
            return authors;
        }
        for (String part : AUTHOR_SEPARATOR.split(author.trim())) {
            if (!MetadataSearchUtils.normalizeText(part).isEmpty()) {
                authors.add(part.trim());
            }
        }
        return authors;
    }

    /**
     * Inflection-tolerant comparison of two keys: words of up to three letters
     * must be equal, longer ones may differ only in the last two letters
     * ("гришаева" / "гришаевой", "дракон" / "дракона").
     */
    static boolean sameWord(String left, String right) {
        if (left.equals(right)) {
            return true;
        }
        int longer = Math.max(left.length(), right.length());
        if (Math.min(left.length(), right.length()) <= 3) {
            return false;
        }
        int common = 0;
        while (common < left.length() && common < right.length() && left.charAt(common) == right.charAt(common)) {
            common++;
        }
        return common >= longer - 2;
    }

    private static double overlap(String wanted, String candidate) {
        List<String> wantedWords = words(wanted);
        List<String> candidateWords = words(candidate);
        if (wantedWords.isEmpty() || candidateWords.isEmpty()) {
            return 0.0;
        }
        long wantedFound = wantedWords.stream()
                .filter(word -> candidateWords.stream().anyMatch(other -> sameWord(word, other)))
                .count();
        long candidateFound = candidateWords.stream()
                .filter(word -> wantedWords.stream().anyMatch(other -> sameWord(word, other)))
                .count();
        if (wantedFound == 0 || candidateFound == 0) {
            return 0.0;
        }
        double recall = (double) wantedFound / wantedWords.size();
        double precision = (double) candidateFound / candidateWords.size();
        return 2 * recall * precision / (recall + precision);
    }

    /**
     * Words of the title. Words of one or two letters ("по", "в", "и") are left
     * out, numbers are kept, unless the title has nothing else: "По лезвию страсти" and "Химера по
     * вызову" share only "по".
     */
    private static List<String> words(String value) {
        List<String> all = new ArrayList<>();
        List<String> meaningful = new ArrayList<>();
        for (String word : Transliteration.latinKey(value).split(" ")) {
            if (!word.isEmpty()) {
                all.add(word);
                // Numbers stay: "Чужой Мир 2. Ломая грани" is not "Чужой мир".
                if (word.length() > 2 || Character.isDigit(word.charAt(0))) {
                    meaningful.add(word);
                }
            }
        }
        return meaningful.isEmpty() ? all : meaningful;
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
