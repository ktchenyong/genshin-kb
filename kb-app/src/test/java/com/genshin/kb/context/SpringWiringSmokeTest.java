package com.genshin.kb.context;

import com.genshin.kb.agent.RuleBasedAgentPort;
import com.genshin.kb.config.KbProperties;
import com.genshin.kb.domain.BuildCalculator;
import com.genshin.kb.domain.EntityLookupService;
import com.genshin.kb.fact.FactCatalogConfig;
import com.genshin.kb.infra.persistence.JdbcGameEntityRepository;
import com.genshin.kb.infra.persistence.JdbcKnowledgeChunkRepository;
import com.genshin.kb.infra.persistence.JdbcKnowledgeEntryRepository;
import com.genshin.kb.retrieval.HybridSearchService;
import com.genshin.kb.retrieval.TokenHashEmbedding;
import com.genshin.kb.tokenizer.ChineseTokenizer;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.AbstractDataSource;

import java.sql.Connection;
import java.sql.SQLException;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 容器装配冒烟测试：用真实 Spring 容器走构造函数选择，避免 standaloneSetup 绕过 DI 的盲区。
 * 只注册 W3 确定性工具链 + 检索所需的 Bean，不依赖 Docker、数据库与 Ollama。
 */
class SpringWiringSmokeTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withPropertyValues("app.kb.embedding.provider=token-hash")
            .withUserConfiguration(FactCatalogConfig.class)
            .withBean(KbProperties.class, () -> new KbProperties("7.3",
                    new KbProperties.Tokenizer("classpath:dict/genshin.dict", "classpath:dict/stop_words.txt"),
                    new KbProperties.Retrieval(20, 20, 60, 8),
                    new KbProperties.Agent(4, 4096, 15000)))
            .withBean(ChineseTokenizer.class, () -> new ChineseTokenizer(
                    "classpath:dict/genshin.dict", "classpath:dict/stop_words.txt"))
            .withBean(JdbcTemplate.class, () -> new JdbcTemplate(new AbstractDataSource() {
                @Override
                public Connection getConnection() throws SQLException {
                    throw new SQLException("容器装配冒烟测试不连数据库");
                }

                @Override
                public Connection getConnection(String username, String password) throws SQLException {
                    return getConnection();
                }
            }))
            .withUserConfiguration(TokenHashEmbedding.class, JdbcGameEntityRepository.class,
                    JdbcKnowledgeEntryRepository.class, JdbcKnowledgeChunkRepository.class,
                    HybridSearchService.class, EntityLookupService.class, BuildCalculator.class,
                    RuleBasedAgentPort.class);

    @Test
    void allW3BeansCanBeConstructedBySpring() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(EntityLookupService.class);
            assertThat(context).hasSingleBean(BuildCalculator.class);
            assertThat(context).hasSingleBean(HybridSearchService.class);
            assertThat(context).hasSingleBean(RuleBasedAgentPort.class);
            assertThat(context).hasSingleBean(JdbcGameEntityRepository.class);
            assertThat(context).hasSingleBean(JdbcKnowledgeEntryRepository.class);
            assertThat(context).hasSingleBean(JdbcKnowledgeChunkRepository.class);
        });
    }
}
