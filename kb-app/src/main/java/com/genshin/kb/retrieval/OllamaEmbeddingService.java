package com.genshin.kb.retrieval;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 调用本地 Ollama /api/embed（bge-m3，1024 维）批量向量化（§2 / §16.1）。
 * 一次 HTTP 请求提交整批文本，避免逐 chunk 调用带来的延迟放大。
 */
@Service
@ConditionalOnProperty(name = "app.kb.embedding.provider", havingValue = "ollama", matchIfMissing = true)
public class OllamaEmbeddingService implements EmbeddingPort {
    private final RestClient restClient;
    private final String baseUrl;
    private final String model;

    public OllamaEmbeddingService(
            @Value("${app.kb.embedding.ollama.base-url:${OLLAMA_BASE_URL:http://localhost:11434}}") String baseUrl,
            @Value("${app.kb.embedding.ollama.model:bge-m3}") String model,
            RestClient.Builder builder) {
        this.baseUrl = baseUrl.replaceAll("/+$", "");
        this.model = model;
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
        Map<String, Object> body = restClient.post()
                .uri(baseUrl + "/api/embed")
                .contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("model", model, "input", texts))
                .retrieve()
                .body(new ParameterizedTypeReference<>() {
                });
        if (body == null || !(body.get("embeddings") instanceof List<?> raw)) {
            throw new IllegalStateException("Ollama /api/embed 未返回 embeddings，请确认已拉取模型 " + model);
        }
        if (raw.size() != texts.size()) {
            throw new IllegalStateException("Ollama 返回向量条数 " + raw.size() + " 与输入 " + texts.size() + " 不一致");
        }
        List<float[]> out = new ArrayList<>(raw.size());
        for (Object item : raw) {
            if (!(item instanceof List<?> values) || values.size() != DIMENSIONS) {
                throw new IllegalStateException("向量维度不等于 " + DIMENSIONS + "，请确认使用 bge-m3 而非其他模型");
            }
            float[] vec = new float[DIMENSIONS];
            for (int i = 0; i < DIMENSIONS; i++) {
                vec[i] = ((Number) values.get(i)).floatValue();
            }
            out.add(vec);
        }
        return out;
    }
}
