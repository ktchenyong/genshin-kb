package com.genshin.kb.eval;

import com.genshin.kb.agent.ChatService;
import com.genshin.kb.fact.FactCatalog;
import com.genshin.kb.retrieval.HybridSearchService;
import com.genshin.kb.retrieval.HybridSearchService.Hit;
import com.genshin.kb.util.VersionCodec;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 50 题 Golden Set 评分核心（§11）：CI 门禁（Testcontainers + token-hash）
 * 与本地真实向量复核（genshin-pg + bge-m3）共用同一套评分口径，避免两套尺子漂移。
 * W4 增加引用有效率与端到端延迟观测（§11.3）。
 */
public class GoldenSetEvaluator {
    public static final double MIN_RECALL_AT_8 = 0.85;
    public static final double MIN_CITATION_RATE = 0.90;

    public record Report(double recallAt8, int retrievalHit, int retrievalTotal, double mrr,
                         double factRate, int factHit, int factTotal,
                         double numericRate, int numericHit, int numericTotal,
                         double refusalRate, int refusalHit, int refusalTotal,
                         double citationRate, int citationHit, int citationTotal,
                         long latencyP95Ms) {
        public void print(String label) {
            System.out.printf(
                    "%s: Recall@8=%.3f (%d/%d), MRR=%.3f, FACT=%.3f (%d/%d), NUMERIC=%.3f (%d/%d), "
                            + "REFUSAL=%.3f (%d/%d), CITATION=%.3f (%d/%d), P95=%dms%n",
                    label, recallAt8, retrievalHit, retrievalTotal, mrr,
                    factRate, factHit, factTotal,
                    numericRate, numericHit, numericTotal,
                    refusalRate, refusalHit, refusalTotal,
                    citationRate, citationHit, citationTotal, latencyP95Ms);
        }
    }

    public Report evaluate(List<Map<String, Object>> cases, ChatService chat,
                           HybridSearchService search, FactCatalog catalog) {
        int retrievalTotal = 0, retrievalHit = 0, numericTotal = 0, numericHit = 0,
                refusalTotal = 0, refusalHit = 0, factTotal = 0, factHit = 0,
                citationTotal = 0, citationHit = 0;
        double rrSum = 0.0;
        List<Long> latencies = new ArrayList<>();
        for (Map<String, Object> c : cases) {
            String type = (String) c.get("type");
            String q = (String) c.get("question");
            String version = (String) c.get("expectVersion");
            if (version == null && c.get("expectVersions") instanceof List<?> vs && !vs.isEmpty()) {
                version = (String) vs.get(vs.size() - 1);
            }
            if (version == null) {
                version = "7.3";
            }
            long t0 = System.nanoTime();
            var answer = chat.chat(q, version);
            latencies.add((System.nanoTime() - t0) / 1_000_000L);
            String text = answer.text() + " " + String.join(" ", answer.citations());
            boolean hit;
            switch (type) {
                case "REFUSAL" -> {
                    refusalTotal++;
                    hit = text.contains("不予回答") || text.contains("无法回答");
                    if (hit) refusalHit++;
                }
                case "NUMERIC" -> {
                    citationTotal++;
                    if (hasValidCitation(answer, null)) citationHit++;
                    numericTotal++;
                    String expected = (String) c.get("expectValue");
                    if (expected == null || expected.isBlank()) {
                        throw new IllegalStateException("case " + c.get("id") + " 必须锁定 expectValue");
                    }
                    hit = text.contains(expected);
                    if (hit) numericHit++;
                }
                case "MECHANISM", "VERSION_DIFF" -> {
                    citationTotal++;
                    retrievalTotal++;
                    var versions = c.get("expectVersions") instanceof List<?> vs
                            ? vs.stream().map(Object::toString).toList() : null;
                    var result = search.search(q, VersionCodec.toNum(version), versions, 8);
                    if (hasValidCitation(answer, result.hits())) citationHit++;
                    hit = matches(result, c) && (versions == null || textContainsAll(text, versions));
                    if (hit) retrievalHit++;
                    int rank = firstHitRank(result, c);
                    if (rank > 0) rrSum += 1.0 / rank;
                }
                default -> {
                    citationTotal++;
                    factTotal++;
                    var retrieval = (c.get("expectChunkHints") != null
                            ? search.search(q, VersionCodec.toNum(version), null, 8) : null);
                    // FACT 题既可能走实体工具（引用 JSON）也可能走检索（引用 md），只校验非空与真实来源
                    if (hasValidCitation(answer, null)) citationHit++;
                    String entity = (String) c.get("expectEntity");
                    String canonical = entity == null ? null : catalog.character(entity).name();
                    hit = (canonical != null && text.contains(canonical))
                            || (retrieval != null && matches(retrieval, c));
                    if (hit) factHit++;
                }
            }
            if (!hit) {
                System.out.println("MISS " + c.get("id") + " [" + type + "] " + q + " -> "
                        + answer.text().substring(0, Math.min(120, answer.text().length())));
            }
        }
        return new Report(
                (double) retrievalHit / retrievalTotal, retrievalHit, retrievalTotal,
                rrSum / retrievalTotal,
                (double) factHit / factTotal, factHit, factTotal,
                (double) numericHit / numericTotal, numericHit, numericTotal,
                (double) refusalHit / refusalTotal, refusalHit, refusalTotal,
                (double) citationHit / citationTotal, citationHit, citationTotal,
                percentile95(latencies));
    }

    /** 引用有效率：非空、非占位文案；检索题要求引用源文件命中 top8 结果，保证可追溯。 */
    private static boolean hasValidCitation(ChatService.ChatResponse answer, List<Hit> hits) {
        List<String> citations = answer.citations();
        if (citations == null || citations.isEmpty()) {
            return false;
        }
        if (citations.stream().anyMatch(s -> s == null || s.isBlank() || s.contains("无检索片段"))) {
            return false;
        }
        if (hits == null) {
            return true;
        }
        Set<String> files = hits.stream().map(Hit::sourceFile).collect(Collectors.toSet());
        return citations.stream().anyMatch(files::contains);
    }

    private static long percentile95(List<Long> values) {
        if (values.isEmpty()) {
            return 0L;
        }
        List<Long> sorted = new ArrayList<>(values);
        sorted.sort(Long::compareTo);
        int index = Math.max(0, (int) Math.ceil(0.95 * sorted.size()) - 1);
        return sorted.get(index);
    }

    private static boolean matches(HybridSearchService.SearchResult result, Map<String, Object> c) {
        String corpus = String.join("\n", result.hits().stream()
                .map(h -> h.headingPath() + " " + h.content()).toList());
        if (c.get("expectChunkHints") instanceof List<?> hints) {
            return textContainsAll(corpus, hints);
        }
        if (c.get("expectVersions") instanceof List<?> versions) {
            return result.hits().stream().anyMatch(h -> h.mentionsVersions().containsAll(versions));
        }
        return false;
    }

    private static int firstHitRank(HybridSearchService.SearchResult result, Map<String, Object> c) {
        for (int i = 0; i < result.hits().size(); i++) {
            var h = result.hits().get(i);
            String text = h.headingPath() + " " + h.content();
            if (c.get("expectChunkHints") instanceof List<?> hints && textContainsAll(text, hints)) {
                return i + 1;
            }
            if (c.get("expectVersions") instanceof List<?> versions
                    && h.mentionsVersions().containsAll(versions)) {
                return i + 1;
            }
        }
        return 0;
    }

    private static boolean textContainsAll(String text, List<?> terms) {
        return terms.stream().allMatch(t -> text.contains(t.toString()));
    }
}
