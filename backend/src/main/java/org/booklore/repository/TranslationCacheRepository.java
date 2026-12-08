package org.booklore.repository;

import org.booklore.model.entity.TranslationCacheEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface TranslationCacheRepository extends JpaRepository<TranslationCacheEntity, Long> {

    Optional<TranslationCacheEntity> findByBookFileIdAndSourceHashAndSourceLangAndTargetLangAndAligned(
            Long bookFileId, String sourceHash, String sourceLang, String targetLang, boolean aligned);

    List<TranslationCacheEntity> findByBookFileIdAndSourceHashInAndSourceLangAndTargetLangAndAligned(
            Long bookFileId, Collection<String> sourceHashes, String sourceLang, String targetLang, boolean aligned);
}
