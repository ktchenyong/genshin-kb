package com.genshin.kb.sql;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Collections;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * W2 末尾 SQL 契约单测（方案 §12）：把 W3 检索链路的三个隐藏坑提前拆掉。
 * 10 条假 chunk 断言：
 *  1) Hikari connection-init-sql 让 SHOW hnsw.iterative_scan = relaxed_order 真正生效
 *  2) version_range @> :q 右开区间（含 version_to=NULL 与 7.4 不失效）
 *  3) kb_or_agg + createArrayOf("text", ...) 对特殊字符免疫
 *  4) EXPLAIN ANALYZE 对比裸 LIMIT 下推 vs ROW_NUMBER 堵死下推
 */
@Testcontainers
class SqlContractTest {
    @Container
    static final PostgreSQLContainer<?> PG = new PostgreSQLContainer<>(
            DockerImageName.parse("pgvector/pgvector:1.0.0-pg18")
                    .asCompatibleSubstituteFor("postgres"))
            .withDatabaseName("genshin_kb_test")
            .withUsername("genshin")
            .withPassword("genshin_dev")
            .withInitScript("db/migration/V001__init.sql");

    private static final String ZERO_VECTOR = "["
            + String.join(",", Collections.nCopies(1024, "0")) + "]";

    private static HikariDataSource dataSource() {
        HikariConfig cfg = new HikariConfig();
        cfg.setJdbcUrl(PG.getJdbcUrl());
        cfg.setUsername(PG.getUsername());
        cfg.setPassword(PG.getPassword());
        // 与 application.yml 的 spring.datasource.hikari.connection-init-sql 完全一致
        cfg.setConnectionInitSql("SET hnsw.iterative_scan = relaxed_order");
        cfg.setMaximumPoolSize(2);
        return new HikariDataSource(cfg);
    }

    @Test
    void verifiesIterativeScanVersionRangeTsqueryAndExplainPlan() throws SQLException {
        try (HikariDataSource ds = dataSource()) {
            JdbcTemplate jt = new JdbcTemplate(ds);
            assertThat(jt.queryForObject("SHOW hnsw.iterative_scan", String.class))
                    .isEqualTo("relaxed_order");
            assertThat(jt.queryForObject("SELECT extversion FROM pg_extension WHERE extname = 'vector'",
                    String.class)).isEqualTo("1.0.0");

            long entryId = insertEntry(jt);
            insertChunk(jt, entryId, 0, "4.2", null, 402, null,
                    "芙宁娜 气氛值 C++ a|b (test) !");
            insertChunk(jt, entryId, 1, "4.2", null, 402, null, "钟离 护盾 岩元素");
            for (int i = 2; i < 6; i++) {
                insertChunk(jt, entryId, i, "4.2", null, 402, null, "测试 内容 " + i);
            }
            insertChunk(jt, entryId, 6, "4.0", "4.2", 400, 402, "旧版 扩散 4.0");
            insertChunk(jt, entryId, 7, "4.0", "4.2", 400, 402, "旧版 蒸发 4.0");
            insertChunk(jt, entryId, 8, "7.3", null, 703, null, "新版 扩散 7.3");
            insertChunk(jt, entryId, 9, "7.3", null, 703, null, "新版 蒸发 7.3");

            // 版本区间右开 [from, to)：7.3/7.4 命中 8 条；4.1 命中 2 条；4.2 命中 8 条
            assertThat(versionMatchCount(jt, 703)).isEqualTo(8);
            assertThat(versionMatchCount(jt, 704)).isEqualTo(8); // version_to=NULL 在 7.4 不失效
            assertThat(versionMatchCount(jt, 401)).isEqualTo(2);
            assertThat(versionMatchCount(jt, 402)).isEqualTo(8);

            // 数组绑定 + 特殊字符 token 不拼 tsquery 串
            List<String> tokens = List.of("芙宁娜", "C++", "a|b", "(test)", "!", "");
            String bm25Sql = """
                    WITH q AS (
                      SELECT kb_or_agg(plainto_tsquery('simple', t)) AS tsq
                      FROM unnest(?::text[]) AS t
                      WHERE t <> ''
                    )
                    SELECT c.id
                    FROM knowledge_chunk c CROSS JOIN q
                    WHERE c.content_tsv @@ q.tsq
                      AND c.version_range @> ?
                    ORDER BY ts_rank_cd(c.content_tsv, q.tsq) DESC
                    LIMIT 20
                    """;
            List<Long> hits = jt.query(conn -> {
                PreparedStatement ps = conn.prepareStatement(bm25Sql);
                ps.setArray(1, conn.createArrayOf("text", tokens.toArray(new String[0])));
                ps.setInt(2, 703);
                return ps;
            }, (rs, i) -> rs.getLong("id"));
            long expectedId = jt.queryForObject(
                    "SELECT min(id) FROM knowledge_chunk WHERE search_tokens LIKE '%芙宁娜%'", Long.class);
            assertThat(hits).contains(expectedId); // 命中含「芙宁娜」的假 chunk

            // EXPLAIN ANALYZE：小表上有 idx_chunk_ver_gist 时优化器可能选 GiST+Sort 而非 HNSW；
            // 关闭 seqscan/bitmapscan/sort 强制锁定「按向量序扫描」路径，验证裸 LIMIT 能下推到 HNSW、
            // 而套 ROW_NUMBER() 必然引入 WindowAgg 阻断下推。W3 真实数据量仍需 EXPLAIN ANALYZE 复核。
            try (Connection conn = ds.getConnection()) {
                try (Statement st = conn.createStatement()) {
                    st.execute("SET enable_seqscan = off");
                    st.execute("SET enable_bitmapscan = off");
                    st.execute("SET enable_sort = off");
                }
                String naked = explain(conn, "EXPLAIN (ANALYZE, COSTS OFF) "
                        + "SELECT id FROM knowledge_chunk WHERE version_range @> 703 "
                        + "ORDER BY embedding <=> '" + ZERO_VECTOR + "'::vector LIMIT 20");
                String windowed = explain(conn, "EXPLAIN (ANALYZE, COSTS OFF) "
                        + "SELECT id FROM (SELECT id, ROW_NUMBER() OVER "
                        + "(ORDER BY embedding <=> '" + ZERO_VECTOR + "'::vector) AS rn "
                        + "FROM knowledge_chunk WHERE version_range @> 703) t WHERE rn <= 20");
                assertThat(naked).contains("Limit", "idx_chunk_hnsw").doesNotContain("WindowAgg");
                assertThat(windowed).contains("WindowAgg");
            }
        }
    }

    private static long insertEntry(JdbcTemplate jt) {
        jt.update("""
                INSERT INTO knowledge_entry
                  (tenant_id, source_type, source_file, source_title, content_hash, ingest_batch_id)
                VALUES ('default', 'CONTRACT_TEST', 'sql-contract.json', 'SQL 契约假数据', ?, 'test-batch')
                """, "0".repeat(64));
        return jt.queryForObject("SELECT id FROM knowledge_entry WHERE ingest_batch_id = 'test-batch'",
                Long.class);
    }

    private static void insertChunk(JdbcTemplate jt, long entryId, int idx, String from, String to,
                                    int fromNum, Integer toNum, String tokens) {
        jt.update("""
                INSERT INTO knowledge_chunk
                  (entry_id, chunk_index, content, search_tokens, token_count, embedding,
                   version_from, version_to, version_from_num, version_to_num,
                   mentions_versions, ingest_batch_id)
                VALUES (?, ?, ?, ?, ?, ?::vector, ?, ?, ?, ?, '{}'::text[], 'test-batch')
                """, entryId, idx, tokens, tokens, 10, ZERO_VECTOR, from, to, fromNum, toNum);
    }

    private static int versionMatchCount(JdbcTemplate jt, int q) {
        Integer n = jt.queryForObject(
                "SELECT count(*) FROM knowledge_chunk WHERE version_range @> ?", Integer.class, q);
        return n == null ? 0 : n;
    }

    private static String explain(Connection conn, String sql) throws SQLException {
        try (Statement st = conn.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            StringBuilder sb = new StringBuilder();
            while (rs.next()) {
                sb.append(rs.getString(1)).append('\n');
            }
            return sb.toString();
        }
    }
}
