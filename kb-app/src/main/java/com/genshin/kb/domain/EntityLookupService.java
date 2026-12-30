package com.genshin.kb.domain;

import com.genshin.kb.domain.repository.GameEntityRepository;
import com.genshin.kb.fact.CharacterFact;
import com.genshin.kb.fact.FactCatalog;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Optional;

/**
 * W2 确定性工具 entity_lookup（§8.1）：
 * 优先经 GameEntityRepository 查 game_entity.aliases（GIN 索引）+ 用 VersionCodec 做版本区间过滤；
 * 数据库不可用时降级到手写 T0 FactCatalog，保证 W2 单测与本地无库开发可用。
 * 本类不含任何 SQL，数据访问全部委托 Repository。
 */
@Service
public class EntityLookupService {
    private static final Logger log = LoggerFactory.getLogger(EntityLookupService.class);

    private final FactCatalog catalog;
    private final GameEntityRepository repository;

    /** Spring 容器入口：多个构造函数时必须显式指定注入哪一个，否则容器会去找无参构造 */
    @Autowired
    public EntityLookupService(FactCatalog catalog, GameEntityRepository repository) {
        this.catalog = catalog;
        this.repository = repository;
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
        if (repository != null) {
            try {
                List<GameEntityRepository.EntityRow> rows = repository.findByAlias(q);
                for (GameEntityRepository.EntityRow row : rows) {
                    if (FactCatalog.active(row.versionFrom(), row.versionTo(), versionNum)) {
                        return Optional.of(new EntitySnapshot(
                                row.code(), row.name(), row.element(), row.weaponType(),
                                row.rarity(), row.signatureWeapon(), row.versionFrom(), row.versionTo(), "DB"));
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
