package com.genshin.kb.ingest;

import com.genshin.kb.config.KbProperties;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;

/**
 * P0 同步入库入口（§6 / §9.1）：按 source_file 逐文件替换写入 PostgreSQL。
 * W1 只完成扫描与 content_hash 脏检查骨架；W2 接入角色 JSON 解析与替换写入，
 * W3 接入攻略 Markdown 切分 + embedding；P1 起由 kb-ingest 的 MQ 消费者复用同一方法。
 */
@Service
public class IndexingService {
    private final KbProperties properties;

    public IndexingService(KbProperties properties) {
        this.properties = properties;
    }

    public IngestResult replaceBySourceFile() {
        List<SourceInfo> sources = new ArrayList<>();
        for (String dir : properties.dataDirs()) {
            Path root = Path.of(dir);
            if (!Files.isDirectory(root)) {
                continue;
            }
            try (var stream = Files.walk(root)) {
                stream.filter(Files::isRegularFile)
                        .filter(p -> {
                            String n = p.getFileName().toString();
                            return n.endsWith(".json") || n.endsWith(".md");
                        })
                        .sorted(Comparator.comparing(Path::toString))
                        .forEach(p -> {
                            try {
                                sources.add(new SourceInfo(
                                        p.toString().replace('\\', '/'),
                                        sha256(Files.readAllBytes(p))));
                            } catch (IOException e) {
                                throw new IllegalStateException("读取语料失败: " + p, e);
                            }
                        });
            } catch (IOException e) {
                throw new IllegalStateException("扫描语料目录失败: " + dir, e);
            }
        }
        return new IngestResult("SCANNED", sources.size(), sources);
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    public record SourceInfo(String sourceFile, String contentHash) {
    }

    public record IngestResult(String status, int docsTotal, List<SourceInfo> sources) {
    }
}
