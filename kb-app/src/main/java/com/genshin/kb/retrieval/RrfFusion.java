package com.genshin.kb.retrieval;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Java 侧 RRF 融合（§7.1）：名次即返回数组下标，未命中路自然贡献 0。
 * 不套 ROW_NUMBER()，不给未召回 id 白送底分，保证双路命中天然高于单路命中。
 */
public final class RrfFusion {
    private RrfFusion() {
    }

    public static void addRrf(Map<Long, Double> acc, List<Long> ids, int k) {
        for (int i = 0; i < ids.size(); i++) {
            acc.merge(ids.get(i), 1.0 / (k + i + 1), Double::sum);
        }
    }

    public static List<Long> fuse(List<Long> vectorIds, List<Long> bm25Ids, int k, int topK) {
        return idsInOrder(scores(vectorIds, bm25Ids, k), topK);
    }

    public static Map<Long, Double> scores(List<Long> vectorIds, List<Long> bm25Ids, int k) {
        Map<Long, Double> score = new HashMap<>();
        addRrf(score, vectorIds, k);
        addRrf(score, bm25Ids, k);
        return new HashMap<>(score);
    }

    public static List<Long> idsInOrder(Map<Long, Double> score, int topK) {
        return new ArrayList<>(score.entrySet()).stream()
                .sorted(Comparator.<Map.Entry<Long, Double>>comparingDouble(Map.Entry::getValue).reversed()
                        .thenComparing(Map.Entry::getKey))
                .limit(topK)
                .map(Map.Entry::getKey)
                .toList();
    }
}
