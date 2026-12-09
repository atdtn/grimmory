package org.booklore.model.dto;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TranslationRequestValidationTest {

    private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

    @Test
    void acceptsTextsLongerThanTheServiceSplitBudget() {
        TranslationRequest request = new TranslationRequest();
        request.setTexts(List.of("a".repeat(25_000)));

        assertTrue(validator.validate(request).isEmpty());
    }

    @Test
    void rejectsNullElementsAndTooManyTexts() {
        TranslationRequest withNull = new TranslationRequest();
        withNull.setTexts(Arrays.asList("Hello", null));
        assertFalse(validator.validate(withNull).isEmpty());

        TranslationRequest tooMany = new TranslationRequest();
        tooMany.setTexts(IntStream.range(0, 201).mapToObj(i -> "text-" + i).toList());
        assertFalse(validator.validate(tooMany).isEmpty());
    }

    @Test
    void limitsContextLength() {
        TranslationRequest request = new TranslationRequest();
        request.setTexts(List.of("Hello"));
        request.setContext("a".repeat(2000));
        assertTrue(validator.validate(request).isEmpty());

        request.setContext("a".repeat(2001));
        assertFalse(validator.validate(request).isEmpty());
    }
}
