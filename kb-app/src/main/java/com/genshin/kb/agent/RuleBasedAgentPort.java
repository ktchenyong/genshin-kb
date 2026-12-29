package com.genshin.kb.agent;

import com.genshin.kb.domain.BuildCalculator;
import com.genshin.kb.domain.EntityLookupService;
import com.genshin.kb.domain.EntityLookupService.EntitySnapshot;
import com.genshin.kb.fact.FactCatalog;
import com.genshin.kb.fact.WeaponFact;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * W2 确定性工具编排占位：先走 entity_lookup / build_calculator，不接 LLM 与 RAG。
 * W3 接入混合检索与引用，W4 接 ChatClient 流式输出；本类保持可单测、零外部依赖。
 */
@Component
public class RuleBasedAgentPort implements AgentPort {
    private final EntityLookupService entityLookup;
    private final BuildCalculator buildCalculator;
    private final FactCatalog catalog;

    public RuleBasedAgentPort(EntityLookupService entityLookup,
                              BuildCalculator buildCalculator,
                              FactCatalog catalog) {
        this.entityLookup = entityLookup;
        this.buildCalculator = buildCalculator;
        this.catalog = catalog;
    }

    @Override
    public AgentAnswer answer(String question, int gameVersionNum, String gameVersion) {
        String q = question == null ? "" : question.trim();
        String mention = findMention(q);
        EntitySnapshot entity = mention == null ? null : entityLookup.lookup(mention, gameVersionNum).orElse(null);

        if (entity != null && isBuildQuestion(q)) {
            return answerBuild(q, entity, gameVersionNum, gameVersion);
        }
        if (entity != null) {
            return answerFact(q, mention, entity, gameVersion);
        }
        return AgentAnswer.of("W2 骨架已就绪：当前版本 " + gameVersion
                + "（版本整数 " + gameVersionNum + "）。已挂载手写 T0 事实目录与确定性工具；"
                + "混合检索、引用与模型编排将在 W3–W4 接入。");
    }

    private AgentAnswer answerBuild(String q, EntitySnapshot entity, int versionNum, String gameVersion) {
        WeaponFact weapon = findWeapon(q);
        if (weapon == null && entity.signatureWeapon() != null) {
            weapon = catalog.weapon(entity.signatureWeapon());
        }
        if (weapon == null) {
            return AgentAnswer.of("已找到角色 " + entity.name()
                    + "，但缺少对应武器数据（data/weapons/*.json），无法计算含专武面板。");
        }
        try {
            var stats = buildCalculator.calculate(entity.code(), weapon.code(), 90, versionNum);
            String metric = metricOf(q);
            String text = switch (metric) {
                case "hp" -> "90 级" + entity.name() + "（武器：" + weapon.name() + "）基础生命值为 "
                        + stats.hp() + "（工具 build_calculator，版本 " + gameVersion + "）。";
                case "atk" -> "90 级" + entity.name() + "（武器：" + weapon.name() + "）基础攻击力为 "
                        + stats.atk() + "（工具 build_calculator，版本 " + gameVersion + "）。";
                case "def" -> "90 级" + entity.name() + "（武器：" + weapon.name() + "）基础防御力为 "
                        + stats.def() + "（工具 build_calculator，版本 " + gameVersion + "）。";
                default -> "90 级" + entity.name() + "（武器：" + weapon.name() + "）基础面板：生命值 "
                        + stats.hp() + " / 攻击力 " + stats.atk() + " / 防御力 " + stats.def()
                        + " / 暴击率 " + stats.critRate() + "% / 暴击伤害 " + stats.critDmg()
                        + "%（工具 build_calculator，版本 " + gameVersion + "）。";
            };
            return new AgentAnswer(text, List.of("data/characters/" + entity.code() + ".json",
                    "data/weapons/" + weapon.code() + ".json"));
        } catch (IllegalArgumentException e) {
            return AgentAnswer.of(e.getMessage());
        }
    }

    private AgentAnswer answerFact(String q, String mention, EntitySnapshot entity, String gameVersion) {
        String text;
        if (q.contains("元素") || q.contains("属性")) {
            text = entity.name() + "是" + entity.displayElement() + "元素角色（工具 entity_lookup，版本 "
                    + gameVersion + "）。";
        } else if (q.contains("武器类型") || q.contains("什么武器")) {
            text = entity.name() + "使用" + entity.weaponType() + "武器（工具 entity_lookup，版本 "
                    + gameVersion + "）。";
        } else if (q.contains("几星") || q.contains("星级")) {
            text = entity.name() + "是 " + entity.rarity() + " 星角色（工具 entity_lookup，版本 "
                    + gameVersion + "）。";
        } else if (q.contains("专武")) {
            WeaponFact w = catalog.weapon(entity.signatureWeapon());
            text = entity.name() + "的专武是" + (w == null ? "暂未录入" : w.name())
                    + "（工具 entity_lookup，版本 " + gameVersion + "）。";
        } else {
            text = "「" + mention + "」指" + entity.name() + "（" + entity.displayElement() + "元素，"
                    + entity.weaponType() + "，" + entity.rarity() + " 星，"
                    + entity.versionFrom() + " 起实装，工具 entity_lookup，版本 " + gameVersion + "）。";
        }
        return new AgentAnswer(text, List.of("data/characters/" + entity.code() + ".json"));
    }

    private boolean isBuildQuestion(String q) {
        return q.contains("面板") || q.contains("白值") || q.contains("生命值")
                || q.contains("攻击力") || q.contains("防御力");
    }

    private static String metricOf(String q) {
        if (q.contains("生命")) {
            return "hp";
        }
        if (q.contains("攻击")) {
            return "atk";
        }
        if (q.contains("防御")) {
            return "def";
        }
        return "all";
    }

    private String findMention(String q) {
        return catalog.aliasIndex().keySet().stream()
                .filter(q::contains)
                .max(Comparator.comparingInt(String::length))
                .orElse(null);
    }

    private WeaponFact findWeapon(String q) {
        List<String> terms = new ArrayList<>();
        for (WeaponFact w : catalog.weapons()) {
            terms.add(w.name());
            terms.addAll(w.aliases());
        }
        return terms.stream().filter(q::contains)
                .max(Comparator.comparingInt(String::length))
                .flatMap(term -> catalog.weapons().stream()
                        .filter(w -> w.name().equals(term) || w.aliases().contains(term))
                        .findFirst())
                .orElse(null);
    }
}
