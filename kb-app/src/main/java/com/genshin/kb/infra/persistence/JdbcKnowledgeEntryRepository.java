package com.genshin.kb.infra.persistence;

import com.genshin.kb.domain.repository.KnowledgeEntryRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

/** knowledge_entry 表的 JdbcTemplate 实现。 */
@Repository
public class JdbcKnowledgeEntryRepository implements KnowledgeEntryRepository {
    private final JdbcTemplate jdbc;

    public JdbcKnowledgeEntryRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<String> findHashBySourceFile(String sourceFile) {
        List<String> hashes = jdbc.query(
                "SELECT content_hash FROM knowledge_entry WHERE tenant_id = 'default' AND source_file = ?",
                (rs, i) -> rs.getString(1), sourceFile);
        return hashes.size() == 1 ? Optional.ofNullable(hashes.get(0).trim()) : Optional.empty();
    }

    @Override
    public void deleteBySourceFile(String sourceFile) {
        jdbc.update("DELETE FROM knowledge_entry WHERE tenant_id = 'default' AND source_file = ?", sourceFile);
    }

    @Override
    public long insert(EntryDraft draft) {
        Long id = jdbc.queryForObject("""
                INSERT INTO knowledge_entry
                    (source_type, source_file, source_title, trust_level, content_hash, ingest_batch_id, status)
                VALUES (?, ?, ?, ?, ?, ?, 'ACTIVE')
                RETURNING id
                """, Long.class, draft.sourceType(), draft.sourceFile(), draft.sourceTitle(),
                draft.trustLevel(), draft.contentHash(), draft.ingestBatchId());
        if (id == null) {
            throw new IllegalStateException("写入 knowledge_entry 失败: " + draft.sourceFile());
        }
        return id;
    }
}
