package org.booklore.service.metadata.match;

import ch.qos.logback.classic.Level;
import org.booklore.model.dto.BookMetadata;
import org.booklore.model.dto.request.FetchMetadataRequest;
import org.booklore.service.metadata.LogCapture;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class MatchLogTest {

    @Test
    void namesTheFirstBookAndItsScore() {
        FetchMetadataRequest request = FetchMetadataRequest.builder()
                .title("Мастер и Маргарита").author("Михаил Булгаков").build();
        BookMetadata found = BookMetadata.builder()
                .title("Мастер и Маргарита").authors(List.of("Михаил Булгаков")).build();

        try (LogCapture logs = new LogCapture(MatchLogTest.class)) {
            MatchLog.results(LoggerFactory.getLogger(MatchLogTest.class), "LitRes", request, List.of(found, found));
            MatchLog.results(LoggerFactory.getLogger(MatchLogTest.class), "LitRes", request, List.of());

            assertThat(logs.messages(Level.INFO)).containsExactly(
                    "LitRes: 2 results for \"Мастер и Маргарита\" by Михаил Булгаков; "
                            + "first \"Мастер и Маргарита\" by [Михаил Булгаков] (score 1.00)",
                    "LitRes: nothing found for \"Мастер и Маргарита\" by Михаил Булгаков");
        }
    }

    @Test
    void fetchingNamesTheRequestedBook() {
        try (LogCapture logs = new LogCapture(MatchLogTest.class)) {
            MatchLog.fetching(LoggerFactory.getLogger(MatchLogTest.class), "FB2.top", null, "Булгаков", "9785170000000");

            assertThat(logs.messages(Level.INFO))
                    .containsExactly("Fetching FB2.top metadata for author Булгаков, ISBN 9785170000000");
        }
    }
}
