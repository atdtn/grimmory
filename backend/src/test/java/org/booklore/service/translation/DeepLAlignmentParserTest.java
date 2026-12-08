package org.booklore.service.translation;

import org.booklore.model.dto.TranslationAlignment;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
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

        assertEquals(List.of(2, 2, 9), alignment.getSegments().stream()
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
        assertNull(malformed.getSegments().get(0).getSourceId());

        TranslationAlignment empty = DeepLAlignmentParser.parse(null, tagged.words());
        assertTrue(empty.getSegments().isEmpty());
    }
}
