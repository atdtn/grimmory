CREATE TABLE book_translation_cache
(
    id              BIGINT AUTO_INCREMENT PRIMARY KEY,
    book_file_id    BIGINT       NOT NULL,
    source_hash     CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    source_lang     VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    target_lang     VARCHAR(12) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    aligned         TINYINT(1)   NOT NULL DEFAULT 0,
    source_text     LONGTEXT     NOT NULL,
    translated_text LONGTEXT     NOT NULL,
    alignment_json  LONGTEXT     NULL,
    created_at      TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    CONSTRAINT uk_book_translation_cache_key
        UNIQUE (book_file_id, source_hash, source_lang, target_lang, aligned),
    CONSTRAINT fk_book_translation_cache_file
        FOREIGN KEY (book_file_id) REFERENCES book_file (id) ON DELETE CASCADE
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_unicode_ci;
