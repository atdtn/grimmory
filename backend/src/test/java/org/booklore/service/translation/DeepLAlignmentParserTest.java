package org.booklore.service.translation;

import org.booklore.model.dto.TranslationAlignment;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DeepLAlignmentParserTest {

    @Test
    @DisplayName("Wraps every word and escapes XML")
    void tag_shouldWrapWordsAndEscape() {
        DeepLWordTagger.Tagged tagged = DeepLWordTagger.tag("Fish & <chips> it's");

        assertEquals(3, tagged.words().size());
        assertEquals(0, tagged.words().get(0).id());
        assertEquals("it's", tagged.words().get(2).text());
        assertTrue(tagged.xml().contains("<x id=\"0\">Fish</x>"));
        assertTrue(tagged.xml().contains("&amp;"));
        assertTrue(tagged.xml().contains("&lt;"));
        assertTrue(tagged.xml().contains("&gt;"));
        assertTrue(tagged.xml().contains("it&apos;s"));
    }

    @Test
    @DisplayName("Parses translated segments and keeps word ids")
    void parse_shouldBuildSegmentsWithSourceIds() {
        DeepLWordTagger.Tagged tagged = DeepLWordTagger.tag("Hello world");
        TranslationAlignment alignment = DeepLAlignmentParser.parse("<x id=\"1\">мир</x> <x id=\"0\">Привет</x>!", tagged.words());

        assertEquals(4, alignment.getSegments().size());
        assertEquals(1, alignment.getSegments().get(0).getSourceId());
        assertEquals("мир", alignment.getSegments().get(0).getText());
        assertNull(alignment.getSegments().get(1).getSourceId());
        assertEquals(0, alignment.getSegments().get(2).getSourceId());
        assertEquals(2, alignment.getSourceWords().size());
        assertEquals(0, alignment.getSourceWords().get(0).getStart());
    }

    @Test
    @DisplayName("Tolerates duplicated, missing and unknown tags")
    void parse_shouldTolerateDeepLQuirks() {
        DeepLWordTagger.Tagged tagged = DeepLWordTagger.tag("one two three");
        TranslationAlignment alignment = DeepLAlignmentParser.parse(
                "<x id=\"2\">три</x> <x id=\"2\">трижды</x> <x id=\"9\">?</x> и", tagged.words());

        assertEquals(List.of(2, 2), alignment.getSegments().stream()
                .map(TranslationAlignment.Segment::getSourceId)
                .filter(id -> id != null)
                .toList());
    }

    @Test
    @DisplayName("Falls back to plain text on malformed or empty output")
    void parse_shouldFallBackToPlainText() {
        DeepLWordTagger.Tagged tagged = DeepLWordTagger.tag("Hello");
        TranslationAlignment malformed = DeepLAlignmentParser.parse("<x id=\"0\">broken", tagged.words());
        assertEquals(1, malformed.getSegments().size());
        assertEquals("broken", malformed.getSegments().get(0).getText());
        assertNull(malformed.getSegments().get(0).getSourceId());

        TranslationAlignment empty = DeepLAlignmentParser.parse(null, tagged.words());
        assertTrue(empty.getSegments().isEmpty());
    }

    @Test
    @DisplayName("Removes self-closing and nested tags from the visible text")
    void parse_shouldStripSelfClosingAndNestedTags() {
        DeepLWordTagger.Tagged tagged = DeepLWordTagger.tag("one two");
        TranslationAlignment alignment = DeepLAlignmentParser.parse(
                "<x id=\"1\"/><x id=\"0\"><x id=\"1\">two</x></x>", tagged.words());

        alignment.getSegments().forEach(segment -> {
            assertFalse(segment.getText().contains("<x"), segment.getText());
            assertFalse(segment.getText().contains("</x>"), segment.getText());
        });
        assertTrue(alignment.getSegments().stream()
                .anyMatch(segment -> "two".equals(segment.getText())
                        && Integer.valueOf(0).equals(segment.getSourceId())));
    }

    @Test
    @DisplayName("Drops unknown, oversized and unclosed tag ids without throwing")
    void parse_shouldDropUnknownAndUnclosedTagIds() {
        DeepLWordTagger.Tagged tagged = DeepLWordTagger.tag("one");
        TranslationAlignment alignment = DeepLAlignmentParser.parse(
                "<x id=\"99999999999999999999\">a</x><x id=\"7\">b</x><x id=\"0\">c", tagged.words());

        alignment.getSegments().forEach(segment -> assertFalse(segment.getText().contains("<x")));
        assertNull(alignment.getSegments().get(0).getSourceId());
        assertNull(alignment.getSegments().get(1).getSourceId());
        assertEquals("c", alignment.getSegments().get(2).getText());
        assertNull(alignment.getSegments().get(2).getSourceId());
    }

    @Test
    @DisplayName("Decodes numeric character entities")
    void parse_shouldDecodeNumericEntities() {
        DeepLWordTagger.Tagged tagged = DeepLWordTagger.tag("it's");
        TranslationAlignment alignment = DeepLAlignmentParser.parse(
                "<x id=\"0\">it&#39;s &#x41;</x>", tagged.words());

        assertEquals("it's A", alignment.getSegments().getFirst().getText());
    }
}
