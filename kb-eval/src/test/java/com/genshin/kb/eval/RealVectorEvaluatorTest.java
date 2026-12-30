package com.genshin.kb.eval;

import com.genshin.kb.agent.ChatService;
import com.genshin.kb.agent.RuleBasedAgentPort;
import com.genshin.kb.config.KbProperties;
import com.genshin.kb.domain.BuildCalculator;
import com.genshin.kb.domain.EntityLookupService;
import com.genshin.kb.fact.FactCatalog;
import com.genshin.kb.infra.persistence.JdbcGameEntityRepository;
import com.genshin.kb.infra.persistence.JdbcKnowledgeChunkRepository;
import com.genshin.kb.infra.persistence.JdbcKnowledgeEntryRepository;
import com.genshin.kb.retrieval.EmbeddingPort;
import com.genshin.kb.retrieval.HybridSearchService;
import com.genshin.kb.retrieval.OllamaEmbeddingService;
import com.genshin.kb.retrieval.QwenEmbeddingService;
import com.genshin.kb.tokenizer.ChineseTokenizer;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.client.RestClient;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 真实向量复核（不参与默认 CI）：连生产同款 PG，使用与入库相同的 Embedding 实现对题目向量化，
 * 在已入库的真实向量上跑同一套 50 题 Golden Set，验证 Recall@8 / 引用有效率门禁。
 * 支持 KB_EMBEDDING_PROVIDER=ollama（默认，bge-m3）与 qwen（云端百炼 text-embedding-v4）。
 *
 * 运行：mvn -pl kb-eval -am test -Dtest=RealVectorEvaluatorTest
 *           -Dkb.eval.real=true -Dsurefire.failIfNoSpecifiedTests=false
 */
@Tag("real-embedding")
@EnabledIfSystemProperty(named = "kb.eval.real", matches = "true")
class RealVectorEvaluatorTest {
    @Test
    void evaluatesWithProductionVectors() {
        String url = System.getenv().getOrDefault("SPRING_DATASOURCE_URL",
                "jdbc:postgresql://localhost:5432/genshin_kb");
        String user = System.getenv().getOrDefault("SPRING_DATASOURCE_USERNAME", "genshin");
        String password = System.getenv().getOrDefault("SPRING_DATASOURCE_PASSWORD", "genshin_dev");
        String provider = System.getenv().getOrDefault("KB_EMBEDDING_PROVIDER", "ollama");
        String qwenBaseUrl = System.getenv().getOrDefault("QWEN_EMBEDDING_BASE_URL",
                "https://dashscope.aliyuncs.com/compatible-mode/v1");
        String ollamaUrl = System.getenv().getOrDefault("OLLAMA_BASE_URL", "http://localhost:11434");
        String model = switch (provider) {
            case "ollama" -> System.getenv().getOrDefault("KB_EMBEDDING_MODEL", "bge-m3");
            case "qwen" -> System.getenv().getOrDefault("QWEN_EMBEDDING_MODEL", "text-embedding-v4");
            default -> throw new IllegalArgumentException("仅支持 ollama / qwen 真实向量评测: " + provider);
        };

        try (HikariDataSource ds = dataSource(url, user, password)) {
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            Integer chunks = jdbc.queryForObject("SELECT count(*) FROM knowledge_chunk", Integer.class);
            assertThat(chunks).as("请先 POST /api/v1/admin/ingest 灌入 90 份语料").isEqualTo(162);
            Integer negativeVectors = jdbc.queryForObject(
                    "SELECT count(*) FROM knowledge_chunk WHERE embedding::text LIKE '%-%'", Integer.class);
            assertThat(negativeVectors).as("库内须为真实向量，而非 token-hash 测试向量").isGreaterThan(0);

            var props = new KbProperties("7.3",
                    new KbProperties.Tokenizer("classpath:dict/genshin.dict", "classpath:dict/stop_words.txt"),
                    new KbProperties.Retrieval(20, 20, 60, 8),
                    new KbProperties.Agent(4, 4096, 15000));
            var tokenizer = new ChineseTokenizer(props.tokenizer().userDict(), props.tokenizer().stopWords());
            var catalog = FactCatalog.load(EvalPaths.resolveDataRoot());
            EmbeddingPort embedding = switch (provider) {
                case "ollama" -> new OllamaEmbeddingService(ollamaUrl, model, RestClient.builder());
                case "qwen" -> new QwenEmbeddingService(qwenBaseUrl, model,
                        System.getenv("QWEN-EMBEDING-KEY"), 10, RestClient.builder());
                default -> throw new IllegalStateException();
            };
            var entityRepo = new JdbcGameEntityRepository(jdbc);
            var search = new HybridSearchService(new JdbcKnowledgeChunkRepository(jdbc), tokenizer, embedding, props);
            var agent = new RuleBasedAgentPort(new EntityLookupService(catalog, entityRepo),
                    new BuildCalculator(catalog), catalog, search);
            var chat = new ChatService(props, agent);

            var report = new GoldenSetEvaluator().evaluate(new GoldenSetRunner().load(), chat, search, catalog);
            report.print("GoldenSet/" + provider + ":" + model);
            assertThat(report.recallAt8()).as(provider + " Recall@8 门禁")
                    .isGreaterThanOrEqualTo(GoldenSetEvaluator.MIN_RECALL_AT_8);
            assertThat(report.numericRate()).as("NUMERIC 准确率").isEqualTo(1.0);
            assertThat(report.refusalRate()).as("越界题拒答率")
                    .isGreaterThanOrEqualTo(GoldenSetEvaluator.MIN_RECALL_AT_8);
            assertThat(report.citationRate()).as("W4 引用有效率门禁")
                    .isGreaterThanOrEqualTo(GoldenSetEvaluator.MIN_CITATION_RATE);
        }
    }

    private static HikariDataSource dataSource(String url, String user, String password) {
        HikariConfig cfg = new HikariConfig();
        cfg.setJdbcUrl(url);
        cfg.setUsername(user);
        cfg.setPassword(password);
        cfg.setConnectionInitSql("SET hnsw.iterative_scan = relaxed_order");
        cfg.setMaximumPoolSize(2);
        return new HikariDataSource(cfg);
    }
}
