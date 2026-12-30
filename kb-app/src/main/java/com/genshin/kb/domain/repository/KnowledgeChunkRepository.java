package com.genshin.kb.domain.repository;

import java.util.List;

/**
 * 知识分块持久化与检索端口（对应 knowledge_chunk 表）。
 *
 * <p>两条召回方法都保持裸 LIMIT 语义，让 LIMIT 下推到 HNSW / GIN 索引；
 * 版本过滤方式由实现按 PG 契约选择（当前版本 int4range、跨版本 text[] 包含），
 * RRF 融合与业务排序留在 HybridSearchService，不进持久层。</p>
 */
public interface KnowledgeChunkRepository {

    void deleteBySourceFile(String sourceFile);

    void insert(ChunkDraft draft);

    /** 向量召回：ORDER BY embedding &lt;=&gt; :vector LIMIT :limit */
    List<Long> vectorRecall(int versionNum, List<String> compareVersions, float[] vector, int limit);

    /** BM25 召回：jieba token 数组 + kb_or_agg OR 聚合，按 ts_rank_cd 排序裸 LIMIT */
    List<Long> bm25Recall(int versionNum, List<String> compareVersions, List<String> tokens, int limit);

    /** 按 RRF 融合后的 id 批量取正文与元数据 */
    List<HitRow> findHitsByIds(List<Long> ids);

    record ChunkDraft(long entryId, int chunkIndex, String headingPath, String content, String searchTokens,
                      int tokenCount, float[] vector, String versionFrom, String versionTo,
                      int versionFromNum, Integer versionToNum, List<String> mentionsVersions,
                      int trustLevel, Long[] entityIds, String ingestBatchId) {
    }

    record HitRow(long id, String content, String headingPath, String versionFrom, String versionTo,
                  List<String> mentionsVersions, String sourceFile, String sourceTitle) {
    }
}
