package com.genshin.kb.infra.persistence;

import com.genshin.kb.domain.repository.KnowledgeChunkRepository;
import com.genshin.kb.domain.repository.KnowledgeEntryRepository;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 持久层实现契约测试：验证 Repository 与 PostgreSQL 的 PG 特有语法与数组绑定。
 * 特别锁定 game_entity 别名的 JDBC 位置参数（早期 :mention 在 JdbcTemplate 下是无效 SQL，
 * 会被 DataAccessException 吞掉并静默降级到 T0 目录）。
 */
@Testcontainers
class RepositoryContractTest {
    @Container
    static final PostgreSQLContainer<?> PG = new PostgreSQLContainer<>(
            DockerImageName.parse("pgvector/pgvector:1.0.0-pg18")
                    .asCompatibleSubstituteFor("postgres"))
            .withDatabaseName("genshin_kb_test")
            .withUsername("genshin")
            .withPassword("genshin_dev")
            .withInitScript("db/migration/V001__init.sql");

    private static HikariDataSource dataSource() {
        HikariConfig cfg = new HikariConfig();
        cfg.setJdbcUrl(PG.getJdbcUrl());
        cfg.setUsername(PG.getUsername());
        cfg.setPassword(PG.getPassword());
        cfg.setConnectionInitSql("SET hnsw.iterative_scan = relaxed_order");
        return new HikariDataSource(cfg);
    }

    @Test
    void findsGameEntityByAliasWithJdbcPlaceholders() {
        try (HikariDataSource ds = dataSource()) {
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            jdbc.update("""
                    INSERT INTO game_entity (entity_type, code, name, aliases, version_from, attributes)
                    VALUES ('CHARACTER', 'FURINA', '芙宁娜', ARRAY['水神','芙宁娜']::text[], '4.2',
                            '{"element":"HYDRO","weaponType":"SWORD","rarity":5,"signatureWeapon":"SPLENDOR_OF_TRANQUIL_WATERS"}'::jsonb)
                    """);
            var repo = new JdbcGameEntityRepository(jdbc);
            var rows = repo.findByAlias("水神");
            assertThat(rows).hasSize(1);
            assertThat(rows.get(0).code()).isEqualTo("FURINA");
            assertThat(rows.get(0).element()).isEqualTo("HYDRO");
            assertThat(rows.get(0).rarity()).isEqualTo(5);
            assertThat(repo.findCodeToId()).containsKey("FURINA");
        }
    }

    @Test
    void insertsAndDeletesEntryWithChunksThroughRepositories() {
        try (HikariDataSource ds = dataSource()) {
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            var entryRepo = new JdbcKnowledgeEntryRepository(jdbc);
            var chunkRepo = new JdbcKnowledgeChunkRepository(jdbc);
            String source = "data/guides/CONTRACT_TEST.md";

            long entryId = entryRepo.insert(new KnowledgeEntryRepository.EntryDraft(
                    "GUIDE", source, "契约测试", 3, "abc123", "batch-contract"));
            assertThat(entryRepo.findHashBySourceFile(source)).contains("abc123");

            chunkRepo.insert(new KnowledgeChunkRepository.ChunkDraft(
                    entryId, 0, "契约测试 / 概览", "芙宁娜 2 命质变", "芙宁娜 2 命质变",
                    4, new float[1024], "4.2", null, 402, null,
                    List.of("4.2", "7.3"), 3, new Long[0], "batch-contract"));
            Integer count = jdbc.queryForObject("SELECT count(*) FROM knowledge_chunk WHERE entry_id = ?",
                    Integer.class, entryId);
            assertThat(count).isEqualTo(1);
            assertThat(chunkRepo.findHitsByIds(List.of(999999L))).isEmpty();

            chunkRepo.deleteBySourceFile(source);
            entryRepo.deleteBySourceFile(source);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM knowledge_chunk", Integer.class)).isZero();
            assertThat(entryRepo.findHashBySourceFile(source)).isEmpty();
        }
    }
}
