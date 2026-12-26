package com.genshin.kb.domain;

import org.springframework.stereotype.Service;

import java.util.Map;

/**
 * W1 最小别名归一（内存占位）；W2 改为查询 game_entity.aliases（GIN 索引）。
 */
@Service
public class EntityLookupService {
    private static final Map<String, String> ALIASES = Map.of(
            "水神", "芙宁娜",
            "芙宁娜", "芙宁娜",
            "岩神", "钟离",
            "钟离", "钟离",
            "雷神", "雷电将军",
            "雷电将军", "雷电将军",
            "草神", "纳西妲",
            "纳西妲", "纳西妲",
            "万叶", "枫原万叶"
    );

    public String canonicalName(String mention) {
        return mention == null ? null : ALIASES.getOrDefault(mention.trim(), mention.trim());
    }
}
