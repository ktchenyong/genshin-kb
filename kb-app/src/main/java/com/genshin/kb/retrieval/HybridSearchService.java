package com.genshin.kb.retrieval;

import com.genshin.kb.config.KbProperties;
import com.genshin.kb.domain.repository.KnowledgeChunkRepository;
import com.genshin.kb.tokenizer.ChineseTokenizer;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * W3 混合检索 kb_hybrid_search（§7.1 / §7.2）：
 * 向量裸 LIMIT K + BM25 token 数组 OR 聚合裸 LIMIT K，Java 侧按返回下标算 RRF；
 * 当前版本用 int4range 区间重叠，跨版本对比用 mentions_versions 包含，不混用。
 * SQL 与 PG 类型绑定全部委托 KnowledgeChunkRepository，本类只负责分词、向量化与 RRF 融合。
 */
@Service
public class HybridSearchService {
    private final KnowledgeChunkRepository repository;
    private final ChineseTokenizer tokenizer;
    private final EmbeddingPort embeddingPort;
    private final KbProperties properties;

    public HybridSearchService(KnowledgeChunkRepository repository, ChineseTokenizer tokenizer,
                               EmbeddingPort embeddingPort, KbProperties properties) {
        this.repository = repository;
        this.tokenizer = tokenizer;
        this.embeddingPort = embeddingPort;
        this.properties = properties;
    }

    public SearchResult search(String query, int versionNum, List<String> compareVersions, int topK) {
        if (query == null || query.isBlank()) {
            return new SearchResult(List.of(), List.of(), List.of());
        }
        KbProperties.Retrieval cfg = properties.retrieval();
        int legLimit = Math.max(cfg.vectorTopK(), cfg.bm25TopK());
        List<String> tokens = tokenizer.tokenizeToTokens(query);
        float[] vector = embeddingPort.embed(query);

        List<Long> vectorIds = repository.vectorRecall(versionNum, compareVersions, vector, legLimit);
        List<Long> bm25Ids = tokens.isEmpty() ? List.of()
                : repository.bm25Recall(versionNum, compareVersions, tokens, legLimit);
        Map<Long, Double> scores = RrfFusion.scores(vectorIds, bm25Ids, cfg.rrfK());
        List<Long> topIds = RrfFusion.idsInOrder(scores, topK);
        List<Hit> hits = loadHits(topIds, scores);
        return new SearchResult(hits, vectorIds, bm25Ids);
    }

    public SearchResult search(String query, int versionNum) {
        return search(query, versionNum, null, properties.retrieval().rerankTopK());
    }

    private List<Hit> loadHits(List<Long> topIds, Map<Long, Double> scores) {
        if (topIds.isEmpty()) {
            return List.of();
        }
        List<KnowledgeChunkRepository.HitRow> rows = repository.findHitsByIds(topIds);
        Map<Long, KnowledgeChunkRepository.HitRow> byId = new java.util.HashMap<>();
        for (KnowledgeChunkRepository.HitRow row : rows) {
            byId.put(row.id(), row);
        }
        List<Hit> ordered = new ArrayList<>(topIds.size());
        for (Long id : topIds) {
            KnowledgeChunkRepository.HitRow row = byId.get(id);
            if (row != null) {
                ordered.add(new Hit(row.id(), row.content(), row.headingPath(), row.versionFrom(),
                        row.versionTo(), row.mentionsVersions(), row.sourceFile(), row.sourceTitle(),
                        scores.getOrDefault(id, 0.0)));
            }
        }
        return List.copyOf(ordered);
    }

    public record Hit(long id, String content, String headingPath, String versionFrom, String versionTo,
                      List<String> mentionsVersions, String sourceFile, String sourceTitle, double rrfScore) {
    }

    public record SearchResult(List<Hit> hits, List<Long> vectorIds, List<Long> bm25Ids) {
    }
}
