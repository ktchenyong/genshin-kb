package com.genshin.kb.context;

import com.genshin.kb.agent.RuleBasedAgentPort;
import com.genshin.kb.domain.BuildCalculator;
import com.genshin.kb.domain.EntityLookupService;
import com.genshin.kb.fact.FactCatalogConfig;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.AbstractDataSource;

import java.sql.Connection;
import java.sql.SQLException;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 容器装配冒烟测试：用真实 Spring 容器走构造函数选择，避免 standaloneSetup 绕过 DI 的盲区。
 * 只注册 W2 确定性工具链所需的 Bean，不依赖 Docker、数据库与 Ollama。
 */
class SpringWiringSmokeTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(FactCatalogConfig.class)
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
            .withUserConfiguration(EntityLookupService.class, BuildCalculator.class, RuleBasedAgentPort.class);

    @Test
    void allW2BeansCanBeConstructedBySpring() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(EntityLookupService.class);
            assertThat(context).hasSingleBean(BuildCalculator.class);
            assertThat(context).hasSingleBean(RuleBasedAgentPort.class);
        });
    }
}
