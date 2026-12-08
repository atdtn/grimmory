package org.booklore.service.translation;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.booklore.BookloreApplication;
import org.booklore.model.entity.BookEntity;
import org.booklore.model.entity.BookFileEntity;
import org.booklore.model.entity.LibraryEntity;
import org.booklore.model.entity.LibraryPathEntity;
import org.booklore.model.entity.TranslationCacheEntity;
import org.booklore.model.enums.BookFileType;
import org.booklore.service.task.TaskCronService;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

@SpringBootTest(classes = BookloreApplication.class)
@Transactional
@TestPropertySource(properties = {
        "spring.flyway.enabled=false",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
        "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.H2Dialect",
        "spring.datasource.url=jdbc:h2:mem:translation-cache;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "app.path-config=build/tmp/test-config",
        "app.bookdrop-folder=build/tmp/test-bookdrop",
        "spring.main.allow-bean-definition-overriding=true",
        "spring.task.scheduling.enabled=false",
        "app.features.oidc-enabled=false"
})
@Import(TranslationCacheServiceIntegrationTest.TestConfig.class)
class TranslationCacheServiceIntegrationTest {

    @Autowired
    private TranslationCacheService cacheService;

    @PersistenceContext
    private EntityManager entityManager;

    @Test
    void save_whenSourceLanguageAuto_shouldPersistAndFindByKey() {
        Long bookFileId = createBookFile();
        String hash = TranslationCacheService.hash("Hello");

        cacheService.save(bookFileId, hash, TranslationService.AUTO_SOURCE_LANG, "RU", false,
                "Hello", "Привет", null);
        entityManager.flush();
        entityManager.clear();

        Map<String, TranslationCacheEntity> found = cacheService.findCached(
                bookFileId, List.of(hash), TranslationService.AUTO_SOURCE_LANG, "RU", false);

        assertThat(found).containsKey(hash);
        assertThat(found.get(hash).getTranslatedText()).isEqualTo("Привет");
    }

    private Long createBookFile() {
        LibraryEntity library = LibraryEntity.builder()
                .name("Translation cache library")
                .icon("book")
                .watch(false)
                .formatPriority(List.of(BookFileType.EPUB))
                .build();
        entityManager.persist(library);
        entityManager.flush();

        LibraryPathEntity libraryPath = LibraryPathEntity.builder()
                .library(library)
                .path("/test/translation-cache")
                .build();
        entityManager.persist(libraryPath);
        entityManager.flush();

        BookEntity book = BookEntity.builder()
                .library(library)
                .libraryPath(libraryPath)
                .addedOn(Instant.now())
                .deleted(false)
                .build();
        entityManager.persist(book);
        entityManager.flush();

        BookFileEntity bookFile = BookFileEntity.builder()
                .book(book)
                .fileName("cache.epub")
                .fileSubPath("")
                .isBookFormat(true)
                .bookType(BookFileType.EPUB)
                .fileSizeKb(10L)
                .initialHash("cache-hash")
                .currentHash("cache-hash")
                .addedOn(Instant.now())
                .build();
        entityManager.persist(bookFile);
        entityManager.flush();
        return bookFile.getId();
    }

    @TestConfiguration
    public static class TestConfig {
        @Bean("flyway")
        @Primary
        public Flyway flyway() {
            return mock(Flyway.class);
        }

        @Bean
        @Primary
        public TaskCronService taskCronService() {
            return mock(TaskCronService.class);
        }
    }
}
