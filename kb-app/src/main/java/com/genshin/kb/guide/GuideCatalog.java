package com.genshin.kb.guide;

import com.genshin.kb.util.VersionCodec;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 攻略 Markdown 的严格解析器：front matter 缺字段、版本倒置、非法版本、空块一律拒绝入库。
 * 不引入 YAML 依赖，front matter 采用受控子集（标量 + 字符串数组 + null），格式见 data/guides/README 模板。
 */
public final class GuideCatalog {
    private static final int MAX_CHUNK_CHARS = 1500;
    private static final int MIN_CHUNK_CHARS = 30;
    private static final Set<String> REQUIRED_KEYS = Set.of(
            "title", "version_from", "version_to", "mentions_versions", "trust_level", "entities", "tags");

    private GuideCatalog() {
    }

    public static List<GuideDoc> load(Path guidesDir) {
        if (!Files.isDirectory(guidesDir)) {
            throw new IllegalArgumentException("攻略目录不存在: " + guidesDir);
        }
        List<Path> files;
        try (var stream = Files.list(guidesDir)) {
            files = stream.filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().endsWith(".md"))
                    .sorted(Comparator.comparing(Path::toString))
                    .toList();
        } catch (IOException e) {
            throw new IllegalStateException("扫描攻略目录失败: " + guidesDir, e);
        }
        List<GuideDoc> docs = new ArrayList<>();
        for (Path p : files) {
            docs.add(parse(p));
        }
        return List.copyOf(docs);
    }

    public static GuideDoc parse(Path file) {
        String sourceFile = file.toString().replace('\\', '/');
        String raw;
        try {
            raw = Files.readString(file, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("读取攻略失败: " + sourceFile, e);
        }
        return parse(sourceFile, raw);
    }

    public static GuideDoc parse(String sourceFile, String raw) {
        if (raw == null || !raw.startsWith("---\n") && !raw.startsWith("---\r\n")) {
            throw new IllegalArgumentException("攻略缺少 front matter: " + sourceFile);
        }
        String normalized = raw.replace("\r\n", "\n");
        int end = normalized.indexOf("\n---", 4);
        if (end < 0) {
            throw new IllegalArgumentException("攻略 front matter 未闭合: " + sourceFile);
        }
        Map<String, String> fields = new LinkedHashMap<>();
        for (String line : normalized.substring(4, end).split("\n")) {
            if (line.isBlank() || line.startsWith("#")) {
                continue;
            }
            int colon = line.indexOf(':');
            if (colon <= 0) {
                throw new IllegalArgumentException("front matter 格式错误 [" + sourceFile + "]: " + line);
            }
            fields.put(line.substring(0, colon).trim(), line.substring(colon + 1).trim());
        }
        for (String key : REQUIRED_KEYS) {
            if (!fields.containsKey(key)) {
                throw new IllegalArgumentException("front matter 缺少 " + key + ": " + sourceFile);
            }
        }
        String title = scalar(fields.get("title"), sourceFile, "title");
        String versionFrom = scalar(fields.get("version_from"), sourceFile, "version_from");
        String versionTo = "null".equals(fields.get("version_to")) || fields.get("version_to").isBlank()
                ? null : scalar(fields.get("version_to"), sourceFile, "version_to");
        int fromNum = VersionCodec.toNum(versionFrom);
        if (versionTo != null && VersionCodec.toNum(versionTo) < fromNum) {
            throw new IllegalArgumentException("version_to 早于 version_from: " + sourceFile);
        }
        List<String> mentions = list(fields.get("mentions_versions"), sourceFile, "mentions_versions");
        mentions.forEach(VersionCodec::toNum);
        if (mentions.isEmpty() || !mentions.contains(versionFrom)) {
            throw new IllegalArgumentException("mentions_versions 必须非空且包含 version_from: " + sourceFile);
        }
        int trustLevel;
        try {
            trustLevel = Integer.parseInt(fields.get("trust_level"));
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("trust_level 必须为整数: " + sourceFile, e);
        }
        if (trustLevel < 0 || trustLevel > 3) {
            throw new IllegalArgumentException("trust_level 越界(0..3): " + sourceFile);
        }
        List<String> entities = list(fields.get("entities"), sourceFile, "entities");
        List<String> tags = list(fields.get("tags"), sourceFile, "tags");
        if (entities.isEmpty() || tags.isEmpty()) {
            throw new IllegalArgumentException("entities 与 tags 均不可为空: " + sourceFile);
        }

        String body = normalized.substring(end + 4).strip();
        List<GuideDoc.GuideChunk> chunks = split(body, title);
        if (chunks.isEmpty()) {
            throw new IllegalArgumentException("攻略正文为空: " + sourceFile);
        }
        return new GuideDoc(sourceFile, title, versionFrom, versionTo, mentions, trustLevel,
                entities, tags, List.copyOf(chunks));
    }

    private static List<GuideDoc.GuideChunk> split(String body, String title) {
        List<GuideDoc.GuideChunk> result = new ArrayList<>();
        String currentHeading = title;
        StringBuilder buf = new StringBuilder();
        for (String line : body.split("\n")) {
            if (line.startsWith("## ")) {
                flush(buf, title + " > " + currentHeading, result);
                currentHeading = line.substring(3).trim();
                buf.setLength(0);
                buf.append(line).append('\n');
            } else {
                buf.append(line).append('\n');
            }
        }
        flush(buf, title + " > " + currentHeading, result);
        return result;
    }

    private static void flush(StringBuilder buf, String heading, List<GuideDoc.GuideChunk> out) {
        String content = buf.toString().strip();
        if (content.isEmpty()) {
            return;
        }
        if (content.length() < MIN_CHUNK_CHARS) {
            throw new IllegalArgumentException("chunk 内容过短(<" + MIN_CHUNK_CHARS + "字): " + heading);
        }
        if (content.length() > MAX_CHUNK_CHARS) {
            throw new IllegalArgumentException("chunk 内容过长(>" + MAX_CHUNK_CHARS + "字): " + heading);
        }
        out.add(new GuideDoc.GuideChunk(out.size(), heading, content));
    }

    private static String scalar(String raw, String file, String key) {
        String v = raw == null ? "" : raw.trim();
        if (v.length() >= 2 && (v.startsWith("\"") && v.endsWith("\"") || v.startsWith("'") && v.endsWith("'"))) {
            v = v.substring(1, v.length() - 1);
        }
        if (v.isBlank()) {
            throw new IllegalArgumentException("front matter 字段为空 " + key + ": " + file);
        }
        return v;
    }

    private static List<String> list(String raw, String file, String key) {
        String v = raw == null ? "" : raw.trim();
        if (!v.startsWith("[") || !v.endsWith("]")) {
            throw new IllegalArgumentException("front matter 数组格式错误 " + key + ": " + file);
        }
        String inner = v.substring(1, v.length() - 1).trim();
        if (inner.isEmpty()) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        for (String item : inner.split(",")) {
            String s = item.trim();
            if (s.length() >= 2 && (s.startsWith("\"") && s.endsWith("\"") || s.startsWith("'") && s.endsWith("'"))) {
                s = s.substring(1, s.length() - 1);
            }
            if (s.isBlank()) {
                throw new IllegalArgumentException("front matter 数组含空元素 " + key + ": " + file);
            }
            out.add(s);
        }
        return List.copyOf(out);
    }
}
