package com.genshin.kb.infra.persistence;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.genshin.kb.domain.repository.GameEntityRepository;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * game_entity 表的 JdbcTemplate 实现。
 * SQL 与 JSONB 列解析集中在此，版本区间过滤由 EntityLookupService 按领域规则执行。
 */
@Repository
public class JdbcGameEntityRepository implements GameEntityRepository {
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String LOOKUP_SQL = """
            SELECT code, name, aliases, version_from, version_to, attributes::text
            FROM game_entity
            WHERE tenant_id = 'default'
              AND entity_type = 'CHARACTER'
              AND deleted_at IS NULL
              AND (aliases @> ARRAY[?]::text[] OR name = ?)
            ORDER BY version_from DESC
            """;

    private final JdbcTemplate jdbc;

    public JdbcGameEntityRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<EntityRow> findByAlias(String mention) {
        return jdbc.query(LOOKUP_SQL, (rs, i) -> {
            Map<String, Object> attrs = parseAttributes(rs.getString("attributes"));
            return new EntityRow(
                    rs.getString("code"),
                    rs.getString("name"),
                    str(attrs.get("element")),
                    str(attrs.get("weaponType")),
                    intOf(attrs.get("rarity")),
                    str(attrs.get("signatureWeapon")),
                    rs.getString("version_from"),
                    rs.getString("version_to"));
        }, mention, mention);
    }

    @Override
    public Map<String, Long> findCodeToId() {
        Map<String, Long> out = new HashMap<>();
        try {
            jdbc.query("SELECT code, id FROM game_entity WHERE tenant_id = 'default'", rs -> {
                out.put(rs.getString("code"), rs.getLong("id"));
            });
        } catch (DataAccessException e) {
            // 表尚未建立或数据库不可用时留空，不影响文本与向量入库
            return out;
        }
        return out;
    }

    private static Map<String, Object> parseAttributes(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            return MAPPER.readValue(json, new TypeReference<>() {
            });
        } catch (Exception e) {
            return Map.of();
        }
    }

    private static String str(Object v) {
        return v == null ? null : v.toString();
    }

    private static int intOf(Object v) {
        return v instanceof Number n ? n.intValue() : 0;
    }
}
