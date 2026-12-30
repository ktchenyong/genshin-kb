package com.genshin.kb.retrieval;

import java.util.List;

/**
 * 1024 维向量化入口（与 knowledge_chunk.embedding vector(1024) 严格对齐）。
 * 支持 Ollama bge-m3（本地）、Qwen text-embedding-v4（云端百炼）与 token-hash（离线单测）三种实现；
 * 切换实现后向量分布不同，必须清库重灌并复跑真实向量评测门禁。
 */
public interface EmbeddingPort {

    int DIMENSIONS = 1024;

    int dimensions();

    List<float[]> embedAll(List<String> texts);

    default float[] embed(String text) {
        List<float[]> out = embedAll(List.of(text));
        if (out.size() != 1) {
            throw new IllegalStateException("向量化返回条数与输入不一致");
        }
        return out.get(0);
    }
}
