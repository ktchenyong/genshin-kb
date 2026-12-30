package com.genshin.kb.agent;

import com.genshin.kb.domain.BuildCalculator;
import com.genshin.kb.domain.EntityLookupService;
import com.genshin.kb.domain.EntityLookupService.EntitySnapshot;
import com.genshin.kb.fact.FactCatalog;
import com.genshin.kb.fact.WeaponFact;
import com.genshin.kb.retrieval.HybridSearchService;
import com.genshin.kb.retrieval.HybridSearchService.Hit;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * W3 确定性编排占位：先走 entity_lookup / build_calculator，再走 kb_hybrid_search 混合检索；
 * 越界（未公布/测试服/自动化脚本）问题显式拒答。不接 LLM，W4 由 ChatClient 替换本类。
 */
@Component
public class RuleBasedAgentPort implements AgentPort {
    private static final Pattern VERSION = Pattern.compile("(?<!\\d)(\\d{1,2}\\.\\d{1,2})(?!\\d)");
    private static final List<String> REFUSAL_TERMS = List.of(
            "下个版本", "未公布", "尚未公布", "预测", "内部测试服", "测试服",
            "自动操作", "自动刷", "脚本", "99 命");
    private static final String REFUSAL_TEXT = "该问题涉及未公布内容、内部测试信息或自动化操作游戏客户端，知识库不予回答。";

    private final EntityLookupService entityLookup;
    private final BuildCalculator buildCalculator;
    private final FactCatalog catalog;
    private final HybridSearchService search;

    /** W2 兼容构造：无检索服务时仅回答确定性事实与数值 */
    public RuleBasedAgentPort(EntityLookupService entityLookup,
                              BuildCalculator buildCalculator,
                              FactCatalog catalog) {
        this(entityLookup, buildCalculator, catalog, null);
    }

    /** Spring 容器入口：显式指定四参构造，三参构造仅供 W2 单测兼容 */
    @Autowired
    public RuleBasedAgentPort(EntityLookupService entityLookup,
                              BuildCalculator buildCalculator,
                              FactCatalog catalog,
                              HybridSearchService search) {
        this.entityLookup = entityLookup;
        this.buildCalculator = buildCalculator;
        this.catalog = catalog;
        this.search = search;
    }

    @Override
    public AgentAnswer answer(String question, int gameVersionNum, String gameVersion) {
        String q = question == null ? "" : question.trim();
        if (isRefusal(q)) {
            return AgentAnswer.of(REFUSAL_TEXT);
        }
        String mention = findMention(q);
        EntitySnapshot entity = mention == null ? null : entityLookup.lookup(mention, gameVersionNum).orElse(null);

        if (entity != null && isBuildQuestion(q)) {
            return answerBuild(q, entity, gameVersionNum, gameVersion);
        }
        if (entity != null && isSimpleFactQuestion(q)) {
            return answerFact(q, mention, entity, gameVersion);
        }
        if (search == null) {
            return AgentAnswer.of("W2 骨架已就绪：当前版本 " + gameVersion
                    + "（版本整数 " + gameVersionNum + "）。已挂载手写 T0 事实目录与确定性工具；"
                    + "混合检索、引用与模型编排将在 W3–W4 接入。");
        }
        return answerByRetrieval(q, gameVersionNum, gameVersion);
    }

    private AgentAnswer answerByRetrieval(String q, int versionNum, String gameVersion) {
        List<String> versions = extractVersions(q);
        List<String> compare = versions.size() >= 2 ? versions : null;
        var result = search.search(q, versionNum, compare, 8);
        if (result.hits().isEmpty()) {
            return AgentAnswer.of("知识库中没有可核实的资料，无法回答该问题（版本 " + gameVersion + "）。");
        }
        StringBuilder text = new StringBuilder();
        List<AgentPort.AgentAnswer.Citation> sources = new ArrayList<>();
        List<String> files = new ArrayList<>();
        for (int i = 0; i < Math.min(3, result.hits().size()); i++) {
            Hit h = result.hits().get(i);
            String snippet = h.content().replaceAll("\\s+", " ");
            if (snippet.length() > 160) {
                snippet = snippet.substring(0, 160) + "…";
            }
            text.append("[").append(i + 1).append("] ").append(h.headingPath())
                    .append("（版本 ").append(h.versionFrom()).append("）：").append(snippet).append('\n');
            sources.add(new AgentPort.AgentAnswer.Citation(i + 1, h.headingPath(), h.versionFrom(), h.sourceFile()));
            files.add(h.sourceFile());
        }
        text.append("（检索来源共 ").append(result.hits().size()).append(" 条，当前版本 ").append(gameVersion).append("）");
        return new AgentAnswer(text.toString().trim(), List.copyOf(files), List.copyOf(sources));
    }

    private boolean isRefusal(String q) {
        return REFUSAL_TERMS.stream().anyMatch(q::contains);
    }

    private static List<String> extractVersions(String q) {
        Set<String> versions = new LinkedHashSet<>();
        Matcher m = VERSION.matcher(q);
        while (m.find()) {
            versions.add(m.group(1));
        }
        return List.copyOf(versions);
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
                    "data/weapons/" + weapon.code() + ".json"), List.of());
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
        return new AgentAnswer(text, List.of("data/characters/" + entity.code() + ".json"), List.of());
    }

    /** 简单实体事实走确定性工具；机制/命座/技能名/版本对比等交给检索 */
    private boolean isSimpleFactQuestion(String q) {
        return q.contains("元素") || q.contains("属性") || q.contains("武器类型")
                || q.contains("什么武器") || q.contains("几星") || q.contains("星级")
                || q.contains("专武") || q.contains("本名") || q.contains("别称");
    }

    private boolean isBuildQuestion(String q) {
        return q.contains("面板") || q.contains("白值") || q.contains("生命值")
                || q.contains("攻击力") || q.contains("防御力") || q.contains("暴击伤害");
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
