package com.genshin.kb.ingest;

import com.genshin.kb.config.KbProperties;
import com.genshin.kb.domain.repository.GameEntityRepository;
import com.genshin.kb.domain.repository.KnowledgeChunkRepository;
import com.genshin.kb.domain.repository.KnowledgeEntryRepository;
import com.genshin.kb.fact.CharacterFact;
import com.genshin.kb.fact.FactCatalog;
import com.genshin.kb.fact.WeaponFact;
import com.genshin.kb.guide.GuideCatalog;
import com.genshin.kb.guide.GuideDoc;
import com.genshin.kb.retrieval.EmbeddingPort;
import com.genshin.kb.tokenizer.ChineseTokenizer;
import com.genshin.kb.util.VersionCodec;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * P0 同步入库入口（§6 / §9.1）：按 source_file 逐文件替换写入 PostgreSQL。
 * 语料涵盖角色/武器 JSON（事实块）与攻略 Markdown（按 ## 切块），
 * 统一走 jieba 分词 + 1024 维向量化 + content_hash 脏检查，P1 由 kb-ingest 复用。
 * Service 只负责切块、脏检查与事务编排，SQL 全部委托 Repository。
 */
@Service
public class IndexingService {
    private final KbProperties properties;
    private final KnowledgeEntryRepository entryRepository;
    private final KnowledgeChunkRepository chunkRepository;
    private final GameEntityRepository entityRepository;
    private final TransactionTemplate tx;
    private final ChineseTokenizer tokenizer;
    private final EmbeddingPort embeddingPort;
    private final FactCatalog catalog;

    public IndexingService(KbProperties properties, KnowledgeEntryRepository entryRepository,
                           KnowledgeChunkRepository chunkRepository, GameEntityRepository entityRepository,
                           TransactionTemplate tx, ChineseTokenizer tokenizer,
                           EmbeddingPort embeddingPort, FactCatalog catalog) {
        this.properties = properties;
        this.entryRepository = entryRepository;
        this.chunkRepository = chunkRepository;
        this.entityRepository = entityRepository;
        this.tx = tx;
        this.tokenizer = tokenizer;
        this.embeddingPort = embeddingPort;
        this.catalog = catalog;
    }

    public IngestResult replaceBySourceFile() {
        String batchId = UUID.randomUUID().toString();
        Map<String, Long> entityIds = entityRepository.findCodeToId();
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
                        .forEach(p -> sources.add(ingestFile(p, batchId, entityIds)));
            } catch (IOException e) {
                throw new IllegalStateException("扫描语料目录失败: " + dir, e);
            }
        }
        return new IngestResult("INGESTED", sources.size(), List.copyOf(sources));
    }

    private SourceInfo ingestFile(Path file, String batchId, Map<String, Long> entityIds) {
        try {
            String sourceFile = file.toString().replace('\\', '/');
            String hash = sha256(Files.readAllBytes(file));
            if (entryRepository.findHashBySourceFile(sourceFile).filter(hash::equals).isPresent()) {
                return new SourceInfo(sourceFile, hash, "UNCHANGED", 0);
            }
            List<ChunkDraft> drafts = buildDrafts(file, sourceFile);
            if (drafts.isEmpty()) {
                return new SourceInfo(sourceFile, hash, "SKIPPED", 0);
            }
            List<float[]> vectors = embeddingPort.embedAll(drafts.stream().map(ChunkDraft::embeddingText).toList());
            if (vectors.size() != drafts.size()) {
                throw new IllegalStateException("向量条数与 chunk 数不一致: " + sourceFile);
            }
            tx.executeWithoutResult(status -> replaceSource(sourceFile, hash, batchId, drafts, vectors, entityIds));
            return new SourceInfo(sourceFile, hash, "REPLACED", drafts.size());
        } catch (IOException e) {
            throw new IllegalStateException("读取语料失败: " + file, e);
        }
    }

    private void replaceSource(String sourceFile, String hash, String batchId,
                               List<ChunkDraft> drafts, List<float[]> vectors, Map<String, Long> entityIds) {
        chunkRepository.deleteBySourceFile(sourceFile);
        entryRepository.deleteBySourceFile(sourceFile);
        ChunkDraft first = drafts.get(0);
        long entryId = entryRepository.insert(new KnowledgeEntryRepository.EntryDraft(
                first.sourceType(), sourceFile, first.title(), first.trustLevel(), hash, batchId));
        for (int i = 0; i < drafts.size(); i++) {
            ChunkDraft d = drafts.get(i);
            String tokens = tokenizer.tokenize(d.embeddingText());
            Long[] eids = d.entityCodes().stream().map(entityIds::get)
                    .filter(java.util.Objects::nonNull).toArray(Long[]::new);
            chunkRepository.insert(new KnowledgeChunkRepository.ChunkDraft(
                    entryId, i, d.headingPath(), d.content(), tokens,
                    tokenizer.tokenizeToTokens(d.embeddingText()).size(), vectors.get(i),
                    d.versionFrom(), d.versionTo(),
                    VersionCodec.toNum(d.versionFrom()),
                    d.versionTo() == null ? null : VersionCodec.toNum(d.versionTo()),
                    d.mentionsVersions(), d.trustLevel(), eids, batchId));
        }
    }

    private List<ChunkDraft> buildDrafts(Path file, String sourceFile) throws IOException {
        String name = file.getFileName().toString();
        if (name.endsWith(".md")) {
            GuideDoc doc = GuideCatalog.parse(file);
            String current = properties.currentGameVersion();
            List<String> mentions = doc.mentionsVersions().contains(current)
                    ? doc.mentionsVersions()
                    : Stream.concat(doc.mentionsVersions().stream(), Stream.of(current)).distinct().toList();
            return doc.chunks().stream()
                    .map(c -> new ChunkDraft("GUIDE", doc.title(), doc.title(), c.headingPath(), c.content(),
                            doc.title() + " " + String.join(" ", doc.tags()) + " " + c.content(),
                            doc.versionFrom(), doc.versionTo(), mentions, doc.trustLevel(), doc.entities()))
                    .toList();
        }
        if (name.endsWith(".json")) {
            String content = Files.readString(file, StandardCharsets.UTF_8);
            if (file.getParent() != null && file.getParent().getFileName().toString().equals("characters")) {
                CharacterFact c = catalog.characterFromJson(content);
                String text = "角色 " + c.name() + "，别名 " + String.join("、", c.aliases())
                        + "，" + c.element() + "元素，" + c.weaponType() + "武器，" + c.rarity() + "星"
                        + "，实装版本 " + c.versionFrom()
                        + "，90 级白值 生命 " + c.baseStats().hp90() + " 攻击 " + c.baseStats().atk90()
                        + " 防御 " + c.baseStats().def90()
                        + "，普通攻击 " + c.talents().normal() + "，元素战技 " + c.talents().skill()
                        + "，元素爆发 " + c.talents().burst() + "，核心机制 " + c.talents().mechanism();
                return List.of(new ChunkDraft("CHARACTER", c.name(), c.name(), sourceFile, text, text,
                        c.versionFrom(), c.versionTo(), List.of(c.versionFrom(), properties.currentGameVersion()),
                        3, List.of(c.code())));
            }
            WeaponFact w = catalog.weaponFromJson(content);
            String text = "武器 " + w.name() + "，别名 " + String.join("、", w.aliases())
                    + "，" + w.weaponType() + "，" + w.rarity() + "星，实装版本 " + w.versionFrom()
                    + "，90 级基础攻击力 " + w.stats90().atk90()
                    + "，副属性 " + w.stats90().subStat() + " " + w.stats90().subStatValue()
                    + "，武器效果 " + w.passive();
            return List.of(new ChunkDraft("WEAPON", w.name(), w.name(), sourceFile, text, text,
                    w.versionFrom(), w.versionTo(), List.of(w.versionFrom(), properties.currentGameVersion()),
                    3, List.of(w.code())));
        }
        return List.of();
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private record ChunkDraft(String sourceType, String title, String sourceTitle, String headingPath,
                              String content, String embeddingText, String versionFrom, String versionTo,
                              List<String> mentionsVersions, int trustLevel, List<String> entityCodes) {
    }

    public record SourceInfo(String sourceFile, String contentHash, String status, int chunks) {
    }

    public record IngestResult(String status, int docsTotal, List<SourceInfo> sources) {
    }
}
