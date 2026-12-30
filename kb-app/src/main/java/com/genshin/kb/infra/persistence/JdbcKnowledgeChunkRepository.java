package com.genshin.kb.infra.persistence;

import com.genshin.kb.domain.repository.KnowledgeChunkRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Array;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * knowledge_chunk 表的 JdbcTemplate 实现（SQL 唯一落点）。
 * 严格保留 HNSW 裸 LIMIT 下推、text[] 原生数组绑定、kb_or_agg OR 聚合与 int4range 版本过滤。
 */
@Repository
public class JdbcKnowledgeChunkRepository implements KnowledgeChunkRepository {
    private static final String VECTOR_SQL_PREFIX = "SELECT id FROM knowledge_chunk WHERE ";
    private static final String VECTOR_SQL_SUFFIX = " ORDER BY embedding <=> ?::vector LIMIT ?";
    private static final String BM25_TSQUERY =
            "(SELECT kb_or_agg(plainto_tsquery('simple', t)) FROM unnest(?::text[]) AS t)";
    private static final String BM25_SQL_PREFIX = "SELECT id FROM knowledge_chunk WHERE ";
    private static final String BM25_SQL_SUFFIX = " AND content_tsv @@ " + BM25_TSQUERY
            + " ORDER BY ts_rank_cd(content_tsv, " + BM25_TSQUERY + ") DESC LIMIT ?";

    private final JdbcTemplate jdbc;

    public JdbcKnowledgeChunkRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void deleteBySourceFile(String sourceFile) {
        jdbc.update("DELETE FROM knowledge_chunk WHERE entry_id IN "
                + "(SELECT id FROM knowledge_entry WHERE tenant_id = 'default' AND source_file = ?)", sourceFile);
    }

    @Override
    public void insert(ChunkDraft d) {
        PgSqlSupport.withConnection(jdbc, "写入 knowledge_chunk 失败: " + d.headingPath(), conn -> {
            try (PreparedStatement ps = conn.prepareStatement("""
                    INSERT INTO knowledge_chunk
                        (entry_id, entity_ids, chunk_index, heading_path, content, search_tokens, token_count,
                         embedding, version_from, version_to, version_from_num, version_to_num,
                         mentions_versions, trust_level, ingest_batch_id)
                    VALUES (?, ?::bigint[], ?, ?, ?, ?, ?, ?::vector, ?, ?, ?, ?, ?::text[], ?, ?)
                    """)) {
                ps.setLong(1, d.entryId());
                ps.setArray(2, PgSqlSupport.bigintArray(conn, d.entityIds()));
                ps.setInt(3, d.chunkIndex());
                ps.setString(4, d.headingPath());
                ps.setString(5, d.content());
                ps.setString(6, d.searchTokens());
                ps.setInt(7, d.tokenCount());
                ps.setString(8, PgSqlSupport.vectorLiteral(d.vector()));
                ps.setString(9, d.versionFrom());
                ps.setString(10, d.versionTo());
                ps.setInt(11, d.versionFromNum());
                ps.setObject(12, d.versionToNum());
                ps.setArray(13, PgSqlSupport.textArray(conn, d.mentionsVersions()));
                ps.setInt(14, d.trustLevel());
                ps.setString(15, d.ingestBatchId());
                ps.executeUpdate();
            }
            return null;
        });
    }

    @Override
    public List<Long> vectorRecall(int versionNum, List<String> compareVersions, float[] vector, int limit) {
        String sql = VECTOR_SQL_PREFIX + versionFilter(compareVersions) + VECTOR_SQL_SUFFIX;
        return PgSqlSupport.withConnection(jdbc, "向量召回 SQL 执行失败", conn -> {
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                int p = bindVersion(ps, conn, versionNum, compareVersions);
                ps.setString(p++, PgSqlSupport.vectorLiteral(vector));
                ps.setInt(p, limit);
                return readIds(ps);
            }
        });
    }

    @Override
    public List<Long> bm25Recall(int versionNum, List<String> compareVersions, List<String> tokens, int limit) {
        String sql = BM25_SQL_PREFIX + versionFilter(compareVersions) + BM25_SQL_SUFFIX;
        return PgSqlSupport.withConnection(jdbc, "BM25 召回 SQL 执行失败", conn -> {
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                int p = bindVersion(ps, conn, versionNum, compareVersions);
                ps.setArray(p++, PgSqlSupport.textArray(conn, tokens));
                ps.setArray(p++, PgSqlSupport.textArray(conn, tokens));
                ps.setInt(p, limit);
                return readIds(ps);
            }
        });
    }

    @Override
    public List<HitRow> findHitsByIds(List<Long> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        String placeholders = String.join(",", Collections.nCopies(ids.size(), "?"));
        Map<Long, HitRow> byId = new HashMap<>();
        jdbc.query("""
                SELECT c.id, c.content, c.heading_path, c.version_from, c.version_to,
                       c.mentions_versions, e.source_file, e.source_title
                FROM knowledge_chunk c JOIN knowledge_entry e ON e.id = c.entry_id
                WHERE c.id IN (""" + placeholders + ")",
                rs -> {
                    long id = rs.getLong("id");
                    Array mentions = rs.getArray("mentions_versions");
                    List<String> versions = mentions == null ? List.of()
                            : List.of((String[]) mentions.getArray());
                    byId.put(id, new HitRow(id, rs.getString("content"), rs.getString("heading_path"),
                            rs.getString("version_from"), rs.getString("version_to"), versions,
                            rs.getString("source_file"), rs.getString("source_title")));
                }, ids.toArray());
        List<HitRow> ordered = new ArrayList<>(ids.size());
        for (Long id : ids) {
            HitRow row = byId.get(id);
            if (row != null) {
                ordered.add(row);
            }
        }
        return List.copyOf(ordered);
    }

    private static String versionFilter(List<String> compareVersions) {
        return isCrossVersion(compareVersions) ? "mentions_versions @> ?::text[]" : "version_range @> ?";
    }

    private static boolean isCrossVersion(List<String> compareVersions) {
        return compareVersions != null && compareVersions.size() >= 2;
    }

    private static int bindVersion(PreparedStatement ps, Connection conn, int versionNum,
                                   List<String> compareVersions) throws SQLException {
        int p = 1;
        if (isCrossVersion(compareVersions)) {
            ps.setArray(p++, PgSqlSupport.textArray(conn, compareVersions));
        } else {
            ps.setInt(p++, versionNum);
        }
        return p;
    }

    private static List<Long> readIds(PreparedStatement ps) throws SQLException {
        List<Long> ids = new ArrayList<>();
        try (ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                ids.add(rs.getLong(1));
            }
        }
        return ids;
    }
}
