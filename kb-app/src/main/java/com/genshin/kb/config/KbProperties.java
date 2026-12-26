package com.genshin.kb.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

/** 对应 application.yml 的 app.kb.* */
@ConfigurationProperties(prefix = "app.kb")
public record KbProperties(
        String currentGameVersion,
        Tokenizer tokenizer,
        Retrieval retrieval,
        Agent agent
) {
    public record Tokenizer(String userDict, String stopWords) {
        public String resolvedStopWords() {
            return stopWords == null || stopWords.isBlank() ? "data/dict/stop_words.txt" : stopWords;
        }
    }

    public record Retrieval(int vectorTopK, int bm25TopK, int rrfK, int rerankTopK) {
    }

    public record Agent(int maxToolCalls, int maxTokens, long timeoutMs) {
    }

    public List<String> dataDirs() {
        return List.of("data/characters", "data/guides");
    }
}
