package org.booklore.service.translation;

import org.booklore.model.dto.TranslationAlignment;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Tolerant parser for DeepL's XML tag handling output. DeepL keeps &lt;x id="N"&gt; tags
 * around the words they wrap, but may reorder, duplicate, drop or merge them.
 * Anything unexpected degrades to plain text; this parser never throws.
 */
public final class DeepLAlignmentParser {

    private static final Pattern TAG = Pattern.compile("<x\\s+id=\"(\\d+)\">(.*?)</x>", Pattern.DOTALL);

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

        List<TranslationAlignment.Segment> segments = new ArrayList<>();
        Matcher matcher = TAG.matcher(translatedXml);
        int last = 0;
        while (matcher.find()) {
            if (matcher.start() > last) {
                segments.add(segment(unescape(translatedXml.substring(last, matcher.start())), null));
            }
            int sourceId = Integer.parseInt(matcher.group(1));
            segments.add(segment(unescape(matcher.group(2)), sourceId));
            last = matcher.end();
        }
        if (last < translatedXml.length()) {
            segments.add(segment(unescape(translatedXml.substring(last)), null));
        }

        alignment.setSegments(segments);
        return alignment;
    }

    private static TranslationAlignment.Segment segment(String text, Integer sourceId) {
        TranslationAlignment.Segment segment = new TranslationAlignment.Segment();
        segment.setText(text);
        segment.setSourceId(sourceId);
        return segment;
    }

    private static String unescape(String value) {
        return value
                .replace("&quot;", "\"")
                .replace("&apos;", "'")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&amp;", "&");
    }
}
