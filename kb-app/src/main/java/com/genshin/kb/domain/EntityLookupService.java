package com.genshin.kb.domain;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.genshin.kb.fact.CharacterFact;
import com.genshin.kb.fact.FactCatalog;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * W2 确定性工具 entity_lookup（§8.1）：
 * 优先查 game_entity.aliases（GIN 索引）+ 用 VersionCodec 做版本区间过滤；
 * 数据库不可用时降级到手写 T0 FactCatalog，保证 W2 单测与本地无库开发可用。
 */
@Service
public class EntityLookupService {
    private static final Logger log = LoggerFactory.getLogger(EntityLookupService.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static final String LOOKUP_SQL = """
            SELECT code, name, aliases, version_from, version_to, attributes::text
            FROM game_entity
            WHERE tenant_id = 'default'
              AND entity_type = 'CHARACTER'
              AND deleted_at IS NULL
              AND (aliases @> ARRAY[:mention]::text[] OR name = :mention)
            ORDER BY version_from DESC
            """;

    private final FactCatalog catalog;
    private final JdbcTemplate jdbcTemplate;

    /** Spring 容器入口：多个构造函数时必须显式指定注入哪一个，否则容器会去找无参构造 */
    @Autowired
    public EntityLookupService(FactCatalog catalog, JdbcTemplate jdbcTemplate) {
        this.catalog = catalog;
        this.jdbcTemplate = jdbcTemplate;
    }

    /** 单测 / 无 Spring 上下文场景的轻量构造（不参与 Spring 自动装配） */
    public EntityLookupService(FactCatalog catalog) {
        this(catalog, null);
    }

    public Optional<EntitySnapshot> lookup(String mention, int versionNum) {
        if (mention == null || mention.isBlank()) {
            return Optional.empty();
        }
        String q = mention.trim();
        if (jdbcTemplate != null) {
            try {
                List<EntitySnapshot> rows = jdbcTemplate.query(LOOKUP_SQL, (rs, i) -> {
                    Map<String, Object> attrs = parseAttributes(rs.getString("attributes"));
                    return new EntitySnapshot(
                            rs.getString("code"),
                            rs.getString("name"),
                            str(attrs.get("element")),
                            str(attrs.get("weaponType")),
                            intOf(attrs.get("rarity")),
                            str(attrs.get("signatureWeapon")),
                            rs.getString("version_from"),
                            rs.getString("version_to"),
                            "DB");
                }, q);
                for (EntitySnapshot row : rows) {
                    if (FactCatalog.active(row.versionFrom(), row.versionTo(), versionNum)) {
                        return Optional.of(row);
                    }
                }
            } catch (DataAccessException e) {
                log.warn("game_entity 查询不可用，降级到手写 T0 事实目录: {}", e.getMessage());
            }
        }
        CharacterFact c = catalog.characterByAlias(q, versionNum);
        if (c == null) {
            return Optional.empty();
        }
        return Optional.of(new EntitySnapshot(c.code(), c.name(), c.element(), c.weaponType(),
                c.rarity(), c.signatureWeapon(), c.versionFrom(), c.versionTo(), "CATALOG"));
    }

    /** W1 兼容入口：仅返回规范角色名（不做版本过滤） */
    public String canonicalName(String mention) {
        if (mention == null || mention.isBlank()) {
            return mention;
        }
        String q = mention.trim();
        CharacterFact c = catalog.aliasIndex().get(q);
        if (c == null) {
            c = catalog.character(q);
        }
        return c != null ? c.name() : mention;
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

    public record EntitySnapshot(
            String code,
            String name,
            String element,
            String weaponType,
            int rarity,
            String signatureWeapon,
            String versionFrom,
            String versionTo,
            String source
    ) {
        public String displayElement() {
            return element == null ? "未知" : switch (element) {
                case "HYDRO" -> "水";
                case "PYRO" -> "火";
                case "ELECTRO" -> "雷";
                case "ANEMO" -> "风";
                case "CRYO" -> "冰";
                case "GEO" -> "岩";
                case "DENDRO" -> "草";
                default -> element;
            };
        }
    }
}
