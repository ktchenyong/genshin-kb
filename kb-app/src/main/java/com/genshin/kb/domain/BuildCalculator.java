package com.genshin.kb.domain;

import com.genshin.kb.fact.CharacterFact;
import com.genshin.kb.fact.FactCatalog;
import com.genshin.kb.fact.WeaponFact;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/**
 * W2 确定性工具 build_calculator（§8.1）：纯 Java 计算，数值不让 LLM 算。
 * 口径：角色 90 级白值 + 武器 90 级白值 + 武器副属性，不含圣遗物与战斗内增益。
 * W2 只支持 90 级精确白值；1–89 级需导入官方成长曲线后开放，避免插值编造数值。
 */
@Service
public class BuildCalculator {
    private final FactCatalog catalog;

    public BuildCalculator(FactCatalog catalog) {
        this.catalog = catalog;
    }

    public BuildStats calculate(String characterCode, String weaponCode, int level, int versionNum) {
        if (level != 90) {
            throw new IllegalArgumentException("W2 仅支持 90 级精确白值；1-89 级需导入成长曲线表");
        }
        CharacterFact c = catalog.character(characterCode);
        if (c == null || !catalog.characterActive(c, versionNum)) {
            throw new IllegalArgumentException("角色不存在或在该版本未实装: " + characterCode + " @" + versionNum);
        }
        if (weaponCode == null || weaponCode.isBlank()) {
            throw new IllegalArgumentException("weaponCode 不能为空");
        }
        WeaponFact w = catalog.weapon(weaponCode);
        if (w == null || !catalog.weaponActive(w, versionNum)) {
            throw new IllegalArgumentException("武器不存在或在该版本未实装: " + weaponCode + " @" + versionNum);
        }
        if (!c.weaponType().equals(w.weaponType())) {
            throw new IllegalArgumentException("武器类型不匹配: " + c.code() + "(" + c.weaponType()
                    + ") 不能装备 " + w.code() + "(" + w.weaponType() + ")");
        }

        double hpPct = 0, atkPct = 0, defPct = 0;
        double critRate = 5.0, critDmg = 50.0, em = 0, er = 0;
        int flatHp = 0, flatAtk = 0, flatDef = 0;

        double v = w.stats90().subStatValue();
        switch (w.stats90().subStat()) {
            case HP_PCT -> hpPct = v;
            case ATK_PCT -> atkPct = v;
            case DEF_PCT -> defPct = v;
            case CRIT_RATE -> critRate += v;
            case CRIT_DMG -> critDmg += v;
            case EM -> em = v;
            case ER -> er = v;
            case HP_FLAT -> flatHp = (int) Math.round(v);
            case ATK_FLAT -> flatAtk = (int) Math.round(v);
            case DEF_FLAT -> flatDef = (int) Math.round(v);
        }

        int hp = (int) Math.round((c.baseStats().hp90() + flatHp) * (1 + hpPct / 100.0));
        int atk = (int) Math.round((c.baseStats().atk90() + w.stats90().atk90() + flatAtk) * (1 + atkPct / 100.0));
        int def = (int) Math.round((c.baseStats().def90() + flatDef) * (1 + defPct / 100.0));

        List<String> basis = new ArrayList<>();
        basis.add("角色 " + c.name() + " 90 级白值: HP " + c.baseStats().hp90()
                + " / ATK " + c.baseStats().atk90() + " / DEF " + c.baseStats().def90());
        String unit = w.stats90().subStat() == WeaponFact.StatKey.EM ? "" : "%";
        basis.add("武器 " + w.name() + " 90 级: 基础攻击 " + w.stats90().atk90()
                + "，副属性 " + w.stats90().subStat() + " +" + v + unit);
        basis.add("口径: 不含圣遗物、天赋与战斗内增益；暴击率基础 5%、暴击伤害基础 50%");
        if (c.signatureWeapon() != null && !c.signatureWeapon().equals(w.code())) {
            basis.add("注意: 当前装备非角色专武");
        }
        return new BuildStats(hp, atk, def, round1(critRate), round1(critDmg),
                round1(em), round1(er), List.copyOf(basis));
    }

    private static double round1(double v) {
        return Math.round(v * 10.0) / 10.0;
    }

    public record BuildStats(
            int hp, int atk, int def,
            double critRate, double critDmg, double elementalMastery, double energyRecharge,
            List<String> basis
    ) {
    }
}
