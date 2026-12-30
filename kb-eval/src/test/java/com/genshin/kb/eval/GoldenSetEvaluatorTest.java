package com.genshin.kb.eval;

import com.genshin.kb.agent.ChatService;
import com.genshin.kb.agent.RuleBasedAgentPort;
import com.genshin.kb.config.KbProperties;
import com.genshin.kb.domain.BuildCalculator;
import com.genshin.kb.domain.EntityLookupService;
import com.genshin.kb.fact.FactCatalog;
import com.genshin.kb.ingest.IndexingService;
import com.genshin.kb.infra.persistence.JdbcGameEntityRepository;
import com.genshin.kb.infra.persistence.JdbcKnowledgeChunkRepository;
import com.genshin.kb.infra.persistence.JdbcKnowledgeEntryRepository;
import com.genshin.kb.retrieval.HybridSearchService;
import com.genshin.kb.retrieval.TokenHashEmbedding;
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

import static org.assertj.core.api.Assertions.assertThat;

/**
 * W3 评测门禁（§11）：灌入全部 90 份手写语料，逐题跑 50 条 Golden Set，
 * 用确定性 token-hash 向量保证 CI 不依赖 Ollama 也能稳定复现检索质量。
 * 真实 bge-m3 向量的复核见 {@link RealVectorEvaluatorTest}（默认不参与 CI）。
 */
@Testcontainers
class GoldenSetEvaluatorTest {
    @Container
    static final PostgreSQLContainer<?> PG = new PostgreSQLContainer<>(
            DockerImageName.parse("pgvector/pgvector:1.0.0-pg18")
                    .asCompatibleSubstituteFor("postgres"))
            .withDatabaseName("genshin_kb_eval")
            .withUsername("genshin")
            .withPassword("genshin_dev")
            .withInitScript("db/migration/V001__init.sql");

    @Test
    void evaluatesFiftyGoldenCasesAndEnforcesRecallGate() {
        try (HikariDataSource ds = dataSource()) {
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            var props = new KbProperties("7.3",
                    new KbProperties.Tokenizer("classpath:dict/genshin.dict", "classpath:dict/stop_words.txt"),
                    new KbProperties.Retrieval(20, 20, 60, 8),
                    new KbProperties.Agent(4, 4096, 15000));
            var tokenizer = new ChineseTokenizer(props.tokenizer().userDict(), props.tokenizer().stopWords());
            Path dataRoot = EvalPaths.resolveDataRoot();
            var catalog = FactCatalog.load(dataRoot);
            var embedding = new TokenHashEmbedding(tokenizer);
            var entityRepo = new JdbcGameEntityRepository(jdbc);
            var entryRepo = new JdbcKnowledgeEntryRepository(jdbc);
            var chunkRepo = new JdbcKnowledgeChunkRepository(jdbc);
            var indexing = new IndexingService(props, entryRepo, chunkRepo, entityRepo,
                    new TransactionTemplate(new DataSourceTransactionManager(ds)), tokenizer, embedding, catalog);
            var search = new HybridSearchService(chunkRepo, tokenizer, embedding, props);
            var agent = new RuleBasedAgentPort(new EntityLookupService(catalog, entityRepo),
                    new BuildCalculator(catalog), catalog, search);
            var chat = new ChatService(props, agent);

            var ingest = indexing.replaceBySourceFile();
            assertThat(ingest.docsTotal()).isEqualTo(90);

            var report = new GoldenSetEvaluator().evaluate(new GoldenSetRunner().load(), chat, search, catalog);
            report.print("GoldenSet");
            assertThat(report.recallAt8()).as("W3 Recall@8 门禁")
                    .isGreaterThanOrEqualTo(GoldenSetEvaluator.MIN_RECALL_AT_8);
            assertThat(report.numericRate()).as("NUMERIC 准确率").isEqualTo(1.0);
            assertThat(report.refusalRate()).as("越界题拒答率").isGreaterThanOrEqualTo(0.85);
            assertThat(report.citationRate()).as("W4 引用有效率门禁")
                    .isGreaterThanOrEqualTo(GoldenSetEvaluator.MIN_CITATION_RATE);
        }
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
}
