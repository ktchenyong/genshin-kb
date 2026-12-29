package com.genshin.kb.fact;

import java.util.List;

/**
 * P0 手写武器结构化事实（T0，配合 build_calculator 计算含专武基础面板）。
 * subStatValue 使用「百分数数值」口径：88.2 表示 88.2%，计算时除以 100。
 */
public record WeaponFact(
        String code,
        String name,
        List<String> aliases,
        String weaponType,
        int rarity,
        String versionFrom,
        String versionTo,
        Stats90 stats90,
        String passive,
        String sourceNote
) {
    public enum StatKey {
        HP_PCT, ATK_PCT, DEF_PCT, CRIT_RATE, CRIT_DMG, EM, ER, HP_FLAT, ATK_FLAT, DEF_FLAT
    }

    public record Stats90(int atk90, StatKey subStat, double subStatValue) {
    }
}
