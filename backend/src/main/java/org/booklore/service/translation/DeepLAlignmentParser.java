package org.booklore.service.translation;

import org.booklore.model.dto.TranslationAlignment;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Tolerant parser for DeepL's XML tag handling output. DeepL keeps &lt;x id="N"&gt; tags
 * around the words they wrap, but may reorder, duplicate, drop or merge them.
 * Anything unexpected degrades to plain text; this parser never throws.
 */
public final class DeepLAlignmentParser {

    private static final Pattern TAG = Pattern.compile("<x\\s+id=\"(\\d+)\">(.*?)</x>", Pattern.DOTALL);
    private static final Pattern TAG_LEFTOVER = Pattern.compile("</?x\\b[^>]*>");
    private static final Pattern DECIMAL_ENTITY = Pattern.compile("&#(\\d+);");
    private static final Pattern HEX_ENTITY = Pattern.compile("&#[xX]([0-9a-fA-F]+);");

    private DeepLAlignmentParser() {
    }

    public static TranslationAlignment parse(String translatedXml, List<DeepLWordTagger.Word> words) {
        TranslationAlignment alignment = new TranslationAlignment();
        alignment.setSourceWords(words.stream().map(word -> {
            TranslationAlignment.SourceWord sourceWord = new TranslationAlignment.SourceWord();
            sourceWord.setId(word.id());
            sourceWord.setStart(word.start());
            sourceWord.setEnd(word.end());
            sourceWord.setText(word.text());
            return sourceWord;
        }).toList());

        if (translatedXml == null || translatedXml.isBlank()) {
            return alignment;
        }

        Set<Integer> validIds = words.stream()
                .map(DeepLWordTagger.Word::id)
                .collect(Collectors.toSet());

        List<TranslationAlignment.Segment> segments = new ArrayList<>();
        Matcher matcher = TAG.matcher(translatedXml);
        int last = 0;
        while (matcher.find()) {
            if (matcher.start() > last) {
                addSegment(segments, translatedXml.substring(last, matcher.start()), null);
            }
            addSegment(segments, matcher.group(2), parseId(matcher.group(1), validIds));
            last = matcher.end();
        }
        if (last < translatedXml.length()) {
            addSegment(segments, translatedXml.substring(last), null);
        }

        alignment.setSegments(segments);
        return alignment;
    }

    private static void addSegment(List<TranslationAlignment.Segment> segments, String raw, Integer sourceId) {
        String cleaned = TAG_LEFTOVER.matcher(raw).replaceAll("");
        if (cleaned.isEmpty()) {
            return;
        }
        segments.add(segment(unescape(cleaned), sourceId));
    }

    private static Integer parseId(String value, Set<Integer> validIds) {
        try {
            int id = Integer.parseInt(value);
            return validIds.contains(id) ? id : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static TranslationAlignment.Segment segment(String text, Integer sourceId) {
        TranslationAlignment.Segment segment = new TranslationAlignment.Segment();
        segment.setText(text);
        segment.setSourceId(sourceId);
        return segment;
    }

    private static String unescape(String value) {
        String decoded = decodeEntities(DECIMAL_ENTITY, value);
        decoded = decodeEntities(HEX_ENTITY, decoded);
        return decoded
                .replace("&quot;", "\"")
                .replace("&apos;", "'")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&amp;", "&");
    }

    private static String decodeEntities(Pattern pattern, String value) {
        Matcher matcher = pattern.matcher(value);
        StringBuilder decoded = new StringBuilder();
        while (matcher.find()) {
            String replacement;
            try {
                int codePoint = matcher.pattern() == HEX_ENTITY
                        ? Integer.parseInt(matcher.group(1), 16)
                        : Integer.parseInt(matcher.group(1));
                replacement = new String(Character.toChars(codePoint));
            } catch (IllegalArgumentException e) {
                replacement = matcher.group();
            }
            matcher.appendReplacement(decoded, Matcher.quoteReplacement(replacement));
        }
        matcher.appendTail(decoded);
        return decoded.toString();
    }
}
