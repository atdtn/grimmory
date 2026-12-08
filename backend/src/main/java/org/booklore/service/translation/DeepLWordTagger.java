package org.booklore.service.translation;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class DeepLWordTagger {

    private static final Pattern WORD = Pattern.compile("[\\p{L}\\p{N}][\\p{L}\\p{N}'’\\-]*");

    private DeepLWordTagger() {
    }

    public record Word(int id, int start, int end, String text) {
    }

    public record Tagged(String xml, List<Word> words) {
    }

    public static Tagged tag(String text) {
        Matcher matcher = WORD.matcher(text);
        StringBuilder xml = new StringBuilder();
        List<Word> words = new ArrayList<>();
        int last = 0;
        int id = 0;
        while (matcher.find()) {
            xml.append(escape(text.substring(last, matcher.start())));
            xml.append("<x id=\"").append(id).append("\">")
                    .append(escape(matcher.group()))
                    .append("</x>");
            words.add(new Word(id, matcher.start(), matcher.end(), matcher.group()));
            last = matcher.end();
            id++;
        }
        xml.append(escape(text.substring(last)));
        return new Tagged(xml.toString(), words);
    }

    public static String escape(String value) {
        return value
                .replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&apos;");
    }
}
