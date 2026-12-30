package com.genshin.kb.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.nio.file.Files;
import java.nio.file.Path;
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

    /** 兼容项目根与 kb-app 模块两种工作目录 */
    public List<String> dataDirs() {
        String prefix = Files.isDirectory(Path.of("data/guides")) ? "data/" : "../data/";
        return List.of(prefix + "characters", prefix + "weapons", prefix + "guides");
    }
}
