package com.genshin.kb.domain.repository;

import java.util.List;
import java.util.Map;

/**
 * 游戏实体持久化端口（对应 game_entity 表）。
 * 只返回原始行，版本区间_active 判定由 EntityLookupService 负责（领域规则不进持久层）。
 */
public interface GameEntityRepository {

    /** 按别名或规范名查询角色实体（aliases GIN 索引），不在此处做版本过滤 */
    List<EntityRow> findByAlias(String mention);

    /** 加载 code -> id 映射，供入库时填充 knowledge_chunk.entity_ids */
    Map<String, Long> findCodeToId();

    record EntityRow(String code, String name, String element, String weaponType,
                     int rarity, String signatureWeapon, String versionFrom, String versionTo) {
    }
}
