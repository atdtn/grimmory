package org.booklore.model.dto;

import lombok.Data;

import java.util.ArrayList;
import java.util.List;

@Data
public class TranslationAlignment {
    private List<SourceWord> sourceWords = new ArrayList<>();
    private List<Segment> segments = new ArrayList<>();

    @Data
    public static class SourceWord {
        private int id;
        private int start;
        private int end;
        private String text;
    }

    @Data
    public static class Segment {
        private String text;
        private Integer sourceId;
    }
}
