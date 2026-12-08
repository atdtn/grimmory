package org.booklore.controller;

import org.booklore.config.security.annotation.CheckBookAccess;
import org.booklore.model.dto.TranslationRequest;
import org.booklore.model.dto.TranslationResponse;
import org.booklore.service.translation.TranslationService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.lang.reflect.Method;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TranslationControllerTest {

    @Mock
    private TranslationService translationService;

    @InjectMocks
    private TranslationController controller;

    @Test
    void translate_returnsTranslatedItems() {
        TranslationRequest request = new TranslationRequest();
        request.setTexts(List.of("Hello"));
        TranslationResponse response = new TranslationResponse();
        TranslationResponse.Item item = new TranslationResponse.Item();
        item.setIndex(0);
        item.setText("Привет");
        response.getItems().add(item);

        when(translationService.translate(1L, 10L, request)).thenReturn(response);

        ResponseEntity<TranslationResponse> result = controller.translate(1L, 10L, request);

        assertEquals(HttpStatus.OK, result.getStatusCode());
        assertNotNull(result.getBody());
        assertEquals("Привет", result.getBody().getItems().getFirst().getText());
        verify(translationService).translate(1L, 10L, request);
    }

    @Test
    void translate_isGuardedByBookAccessCheck() throws NoSuchMethodException {
        Method method = TranslationController.class.getMethod(
                "translate", Long.class, Long.class, TranslationRequest.class);

        CheckBookAccess access = method.getAnnotation(CheckBookAccess.class);

        assertNotNull(access, "the endpoint must check access to the requested book");
        assertEquals("bookId", access.bookIdParam());
    }
}
