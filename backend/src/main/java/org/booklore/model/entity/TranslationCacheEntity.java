package org.booklore.model.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

@Entity
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Table(name = "book_translation_cache", uniqueConstraints = @UniqueConstraint(
        name = "uk_book_translation_cache_key",
        columnNames = {"book_file_id", "source_hash", "source_lang", "target_lang", "aligned"}))
public class TranslationCacheEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "book_file_id", nullable = false)
    private Long bookFileId;

    @Column(name = "source_hash", nullable = false, length = 64)
    private String sourceHash;

    @Column(name = "source_lang", nullable = false, length = 12)
    private String sourceLang;

    @Column(name = "target_lang", nullable = false, length = 12)
    private String targetLang;

    @Column(nullable = false)
    private boolean aligned;

    @Column(name = "source_text", nullable = false, columnDefinition = "LONGTEXT")
    private String sourceText;

    @Column(name = "translated_text", nullable = false, columnDefinition = "LONGTEXT")
    private String translatedText;

    @Column(name = "alignment_json", columnDefinition = "LONGTEXT")
    private String alignmentJson;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
}
