package com.genshin.kb.eval;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

/**
 * W1：加载 50 条 Golden Set 并输出基线报告（此时无检索，允许全红）。
 * W3：接入 /api/v1/chat/stream，逐题把 expectVersion 作为请求体 version 传入，
 *      计算 Recall@8 / MRR；W4 起作为 CI 门禁（mvn -pl kb-eval -am test）。
 */
public class GoldenSetRunner {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    public List<Map<String, Object>> load() {
        try (InputStream in = getClass().getClassLoader().getResourceAsStream("golden-set.jsonl")) {
            if (in == null) {
                throw new IllegalStateException("未找到 classpath:golden-set.jsonl");
            }
            try (var reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
                return reader.lines()
                        .filter(l -> !l.isBlank())
                        .map(l -> {
                            try {
                                return MAPPER.readValue(l, new TypeReference<Map<String, Object>>() {
                                });
                            } catch (IOException e) {
                                throw new IllegalStateException("Golden Set JSON 解析失败: " + l, e);
                            }
                        })
                        .toList();
            }
        } catch (IOException e) {
            throw new IllegalStateException("读取 golden-set.jsonl 失败", e);
        }
    }

    public static void main(String[] args) {
        var cases = new GoldenSetRunner().load();
        System.out.println("Loaded " + cases.size() + " golden cases (W1 baseline; retrieval lands in W3)");
    }
}
