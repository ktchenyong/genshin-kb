package com.genshin.kb.domain.repository;

import java.util.Optional;

/**
 * 知识来源条目持久化端口（对应 knowledge_entry 表）。
 * Service 通过 content_hash 做脏检查与事务编排，SQL 细节全部下沉到 infra.persistence。
 */
public interface KnowledgeEntryRepository {

    Optional<String> findHashBySourceFile(String sourceFile);

    void deleteBySourceFile(String sourceFile);

    long insert(EntryDraft draft);

    record EntryDraft(String sourceType, String sourceFile, String sourceTitle,
                      int trustLevel, String contentHash, String ingestBatchId) {
    }
}
