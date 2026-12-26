package com.genshin.kb.tokenizer;

import com.huaban.analysis.jieba.JiebaSegmenter;
import com.huaban.analysis.jieba.WordDictionary;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

/**
 * 摄入侧与查询侧共用同一个中文分词器，保证索引/查询词表一致（§5.1）。
 * 只从 yml 配置的词典文件加载领域词，不硬编码 DictUtil.addWord（该类不存在）。
 * 不去重（无 distinct），保留词频与位置，ts_rank_cd 才能区分相关度。
 */
@Component
public class ChineseTokenizer {
    private static final Set<String> DEFAULT_STOP_WORDS = Set.of(
            "什么", "多少", "怎么样", "怎么", "哪些", "是否", "可以",
            "是", "的", "吗", "呢", "了", "和", "与", "有");

    private final JiebaSegmenter segmenter = new JiebaSegmenter();
    private final Set<String> stopWords;

    public ChineseTokenizer(
            @Value("${app.kb.tokenizer.user-dict:data/dict/genshin.dict}") String userDictPath,
            @Value("${app.kb.tokenizer.stop-words:data/dict/stop_words.txt}") String stopWordsPath) {
        loadUserDict(userDictPath);
        this.stopWords = loadStopWords(stopWordsPath);
    }

    /** 返回 token 列表；不去重，保留重复词频 */
    public List<String> tokenizeToTokens(String text) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        return segmenter.process(text, JiebaSegmenter.SegMode.SEARCH).stream()
                .map(w -> w.word.toLowerCase())
                .filter(w -> w.length() > 1 && !stopWords.contains(w))
                .toList();
    }

    /** 写入 knowledge_chunk.search_tokens 的空格分隔文本；查询侧直接用 tokenizeToTokens 传 text[] */
    public String tokenize(String text) {
        return String.join(" ", tokenizeToTokens(text));
    }

    private void loadUserDict(String location) {
        try {
            List<String> lines = readLines(location);
            // jieba 的 loadUserDict 会直接解析每行第 2 列为词频，注释行会抛 NumberFormatException
            List<String> valid = lines.stream()
                    .map(String::trim)
                    .filter(l -> !l.isEmpty() && !l.startsWith("#"))
                    .toList();
            Path temp = Path.of(System.getProperty("java.io.tmpdir"), "genshin-kb-user.dict");
            Files.write(temp, valid, StandardCharsets.UTF_8);
            WordDictionary.getInstance().loadUserDict(temp);
        } catch (IOException e) {
            throw new IllegalStateException("无法加载领域词典: " + location, e);
        }
    }

    private Set<String> loadStopWords(String location) {
        try {
            List<String> lines = readLines(location).stream()
                    .map(String::trim)
                    .filter(l -> !l.isEmpty() && !l.startsWith("#"))
                    .toList();
            return lines.isEmpty() ? DEFAULT_STOP_WORDS : Set.copyOf(lines);
        } catch (IOException e) {
            return DEFAULT_STOP_WORDS;
        }
    }

    private List<String> readLines(String location) throws IOException {
        if (location.startsWith("classpath:")) {
            String resource = location.substring("classpath:".length());
            try (InputStream in = getClass().getClassLoader().getResourceAsStream(resource)) {
                if (in == null) {
                    throw new IOException("classpath 资源不存在: " + resource);
                }
                return new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))
                        .lines().toList();
            }
        }
        Path path = Path.of(location);
        if (!Files.exists(path)) {
            throw new IOException("词典文件不存在: " + path.toAbsolutePath());
        }
        return Files.readAllLines(path, StandardCharsets.UTF_8);
    }
}
