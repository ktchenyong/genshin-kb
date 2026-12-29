package com.genshin.kb.fact;

import java.util.List;

/**
 * P0 手写角色结构化事实（T0，方案 §4.2）。
 * 字段与 data/characters/*.json 一一对应；Jackson 严格模式拒绝未知字段，防止拼写错误静默入库。
 */
public record CharacterFact(
        String code,
        String name,
        List<String> aliases,
        String element,
        String weaponType,
        int rarity,
        String versionFrom,
        String versionTo,
        BaseStats baseStats,
        Talents talents,
        List<Constellation> constellations,
        String signatureWeapon,
        String sourceNote
) {
    public record BaseStats(int hp90, int atk90, int def90) {
    }

    public record Talents(String normal, String skill, String burst, String mechanism) {
    }

    public record Constellation(int level, String name, String effect) {
    }
}
