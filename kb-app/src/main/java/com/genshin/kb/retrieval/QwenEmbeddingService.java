package com.genshin.kb.retrieval;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * 阿里云百炼 text-embedding-v4（OpenAI 兼容 /embeddings，默认输出 1024 维）。
 * 只做「文本 → 1024 维浮点向量」，不生成文字、不参与问答；答案仍由 Java 检索与规则组装。
 * 密钥来自环境变量 QWEN-EMBEDING-KEY，禁止写入代码、配置或镜像。
 * 百炼单次请求最多 10 条文本，embedAll 内部自动分批并按 index 还原顺序。
 */
@Service
@ConditionalOnProperty(name = "app.kb.embedding.provider", havingValue = "qwen")
public class QwenEmbeddingService implements EmbeddingPort {
    static final int MAX_BATCH = 10;

    private final RestClient restClient;
    private final String endpoint;
    private final String model;
    private final String apiKey;
    private final int batchSize;

    public QwenEmbeddingService(
            @Value("${app.kb.embedding.qwen.base-url:https://dashscope.aliyuncs.com/compatible-mode/v1}") String baseUrl,
            @Value("${app.kb.embedding.qwen.model:text-embedding-v4}") String model,
            @Value("${app.kb.embedding.qwen.api-key:}") String configuredKey,
            @Value("${app.kb.embedding.qwen.batch-size:10}") int batchSize,
            RestClient.Builder builder) {
        this.apiKey = requireApiKey(configuredKey, System.getenv("QWEN-EMBEDING-KEY"));
        this.endpoint = baseUrl.replaceAll("/+$", "") + "/embeddings";
        this.model = model;
        this.batchSize = Math.min(Math.max(batchSize, 1), MAX_BATCH);
        this.restClient = builder.build();
    }

    @Override
    public int dimensions() {
        return DIMENSIONS;
    }

    @Override
    public List<float[]> embedAll(List<String> texts) {
        if (texts == null || texts.isEmpty()) {
            return List.of();
        }
        List<float[]> out = new ArrayList<>(texts.size());
        for (int start = 0; start < texts.size(); start += batchSize) {
            List<String> batch = texts.subList(start, Math.min(start + batchSize, texts.size()));
            Map<String, Object> body = Map.of(
                    "model", model,
                    "input", batch,
                    "dimensions", DIMENSIONS,
                    "encoding_format", "float");
            Map<String, Object> response = restClient.post()
                    .uri(endpoint)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + apiKey)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(new ParameterizedTypeReference<>() {
                    });
            if (response == null || !(response.get("data") instanceof List<?> raw)
                    || raw.size() != batch.size()) {
                throw new IllegalStateException(
                        "百炼 /embeddings 返回条数 " + (response == null ? 0 : rawSize(response))
                                + " 与输入 " + batch.size() + " 不一致，请检查模型 " + model + " 与 QWEN-EMBEDING-KEY");
            }
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> items = (List<Map<String, Object>>) raw;
            items.sort(Comparator.comparingInt(m -> ((Number) m.get("index")).intValue()));
            for (Map<String, Object> item : items) {
                if (!(item.get("embedding") instanceof List<?> values) || values.size() != DIMENSIONS) {
                    throw new IllegalStateException(
                            "百炼返回向量维度不等于 " + DIMENSIONS + "，请确认模型支持 1024 维（text-embedding-v4）");
                }
                float[] vec = new float[DIMENSIONS];
                for (int i = 0; i < DIMENSIONS; i++) {
                    vec[i] = ((Number) values.get(i)).floatValue();
                }
                out.add(vec);
            }
        }
        return out;
    }

    static String requireApiKey(String configuredKey, String envKey) {
        String key = (configuredKey == null || configuredKey.isBlank()) ? envKey : configuredKey;
        if (key == null || key.isBlank()) {
            throw new IllegalStateException(
                    "provider=qwen 时必须配置环境变量 QWEN-EMBEDING-KEY（阿里云百炼 API Key）");
        }
        return key.trim();
    }

    private static int rawSize(Map<String, Object> response) {
        return response.get("data") instanceof List<?> list ? list.size() : 0;
    }
}
