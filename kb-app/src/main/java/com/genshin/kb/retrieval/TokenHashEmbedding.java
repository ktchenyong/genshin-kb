package com.genshin.kb.retrieval;

import com.genshin.kb.tokenizer.ChineseTokenizer;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 确定性离线测试向量（仅单测 / 无模型评测使用，生产严禁启用）。
 * 用与入库/查询同一套 ChineseTokenizer 分词，把 token 词频哈希到 1024 维并 L2 归一化，
 * 使共享领域词的文本余弦相似度更高，可在没有 Ollama 的环境下真实验证 HNSW + RRF 链路。
 */
@Service
@ConditionalOnProperty(name = "app.kb.embedding.provider", havingValue = "token-hash")
public class TokenHashEmbedding implements EmbeddingPort {
    private final ChineseTokenizer tokenizer;

    public TokenHashEmbedding(ChineseTokenizer tokenizer) {
        this.tokenizer = tokenizer;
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
        for (String text : texts) {
            float[] vec = new float[DIMENSIONS];
            Map<String, Integer> freq = new HashMap<>();
            for (String token : tokenizer.tokenizeToTokens(text)) {
                freq.merge(token, 1, Integer::sum);
            }
            for (var e : freq.entrySet()) {
                int idx = Math.floorMod(e.getKey().hashCode(), DIMENSIONS);
                vec[idx] += 1.0f + (float) Math.log(e.getValue());
            }
            double norm = 0.0;
            for (float v : vec) {
                norm += v * v;
            }
            norm = Math.sqrt(norm);
            if (norm > 0) {
                for (int i = 0; i < DIMENSIONS; i++) {
                    vec[i] /= (float) norm;
                }
            }
            out.add(vec);
        }
        return out;
    }
}
