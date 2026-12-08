package org.booklore.model.dto;

import lombok.Data;

import java.util.ArrayList;
import java.util.List;

@Data
public class TranslationResponse {
    private List<Item> items = new ArrayList<>();

    @Data
    public static class Item {
        private int index;
        private String sourceHash;
        private String text;
        private boolean cached;
        private TranslationAlignment alignment;
    }
}
