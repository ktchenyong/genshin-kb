package com.genshin.kb.retrieval;

import com.genshin.kb.config.KbProperties;
import com.genshin.kb.fact.FactCatalog;
import com.genshin.kb.ingest.IndexingService;
import com.genshin.kb.infra.persistence.JdbcGameEntityRepository;
import com.genshin.kb.infra.persistence.JdbcKnowledgeChunkRepository;
import com.genshin.kb.infra.persistence.JdbcKnowledgeEntryRepository;
import com.genshin.kb.tokenizer.ChineseTokenizer;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * W3 容器集成测试（§12）：真实 PG + pgvector 1.0 跑通 90 份语料入库、幂等替换、
 * 混合检索裸 LIMIT + Java 侧 RRF + 版本区间/跨版本对比分支。
 */
@Testcontainers
class HybridSearchIntegrationTest {
    @Container
    static final PostgreSQLContainer<?> PG = new PostgreSQLContainer<>(
            DockerImageName.parse("pgvector/pgvector:1.0.0-pg18")
                    .asCompatibleSubstituteFor("postgres"))
            .withDatabaseName("genshin_kb_test")
            .withUsername("genshin")
            .withPassword("genshin_dev")
            .withInitScript("db/migration/V001__init.sql");

    private static KbProperties properties() {
        return new KbProperties("7.3",
                new KbProperties.Tokenizer("classpath:dict/genshin.dict", "classpath:dict/stop_words.txt"),
                new KbProperties.Retrieval(20, 20, 60, 8),
                new KbProperties.Agent(4, 4096, 15000));
    }

    private static FactCatalog catalog() {
        Path root = Files.isDirectory(Path.of("data/characters")) ? Path.of("data") : Path.of("../data");
        return FactCatalog.load(root);
    }

    private static HikariDataSource dataSource() {
        HikariConfig cfg = new HikariConfig();
        cfg.setJdbcUrl(PG.getJdbcUrl());
        cfg.setUsername(PG.getUsername());
        cfg.setPassword(PG.getPassword());
        cfg.setConnectionInitSql("SET hnsw.iterative_scan = relaxed_order");
        cfg.setMaximumPoolSize(2);
        return new HikariDataSource(cfg);
    }

    @Test
    void ingestsAllCorpusIdempotentlyAndRetrievesMechanismsAndVersionDiffs() {
        try (HikariDataSource ds = dataSource()) {
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            var props = properties();
            var tokenizer = new ChineseTokenizer(props.tokenizer().userDict(), props.tokenizer().stopWords());
            var tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
            var entityRepo = new JdbcGameEntityRepository(jdbc);
            var entryRepo = new JdbcKnowledgeEntryRepository(jdbc);
            var chunkRepo = new JdbcKnowledgeChunkRepository(jdbc);
            var indexing = new IndexingService(props, entryRepo, chunkRepo, entityRepo, tx, tokenizer,
                    new TokenHashEmbedding(tokenizer), catalog());
            var search = new HybridSearchService(chunkRepo, tokenizer,
                    new TokenHashEmbedding(tokenizer), props);

            var first = indexing.replaceBySourceFile();
            assertThat(first.docsTotal()).isEqualTo(90); // 9 角色 + 9 武器 + 72 攻略
            assertThat(first.sources()).allSatisfy(s -> assertThat(s.status()).isEqualTo("REPLACED"));
            Integer chunks = jdbc.queryForObject("SELECT count(*) FROM knowledge_chunk", Integer.class);
            assertThat(chunks).isGreaterThanOrEqualTo(162);

            var second = indexing.replaceBySourceFile();
            assertThat(second.sources()).allSatisfy(s -> assertThat(s.status()).isEqualTo("UNCHANGED"));
            assertThat(jdbc.queryForObject("SELECT count(*) FROM knowledge_chunk", Integer.class))
                    .isEqualTo(chunks);

            // MECHANISM：命座 2 命/6 命必须命中 G001
            var furina = search.search("芙宁娜几命质变？", 703);
            assertThat(concatTop8(furina)).contains("2 命", "6 命");

            // VERSION_DIFF：跨版本对比走 mentions_versions 分支
            var swirl = search.search("4.0 和 7.3 的扩散反应有什么不同？", 703, List.of("4.0", "7.3"), 8);
            assertThat(concatTop8(swirl)).contains("扩散反应", "4.0", "7.3");
            assertThat(swirl.hits()).allSatisfy(h -> assertThat(h.mentionsVersions())
                    .contains("4.0", "7.3"));
        }
    }

    private static String concatTop8(HybridSearchService.SearchResult result) {
        return String.join("\n", result.hits().stream().map(HybridSearchService.Hit::content).toList());
    }
}
