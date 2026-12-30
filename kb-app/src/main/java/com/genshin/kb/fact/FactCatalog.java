package com.genshin.kb.fact;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.genshin.kb.util.VersionCodec;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * 手写 T0 事实目录：加载并严格校验 data/characters/*.json 与 data/weapons/*.json。
 * 同时提供按别名/版本查角色的确定性能力，作为 W2 entity_lookup 的内存兜底与单测夹具来源。
 */
public final class FactCatalog {
    private static final ObjectMapper MAPPER = new ObjectMapper()
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
    private static final Pattern CODE = Pattern.compile("^[A-Z][A-Z0-9_]+$");
    private static final Set<String> ELEMENTS = Set.of(
            "HYDRO", "PYRO", "ELECTRO", "ANEMO", "CRYO", "GEO", "DENDRO");
    private static final Set<String> WEAPON_TYPES = Set.of(
            "SWORD", "CLAYMORE", "POLEARM", "CATALYST", "BOW");

    private final Map<String, CharacterFact> charactersByCode;
    private final Map<String, WeaponFact> weaponsByCode;
    private final Map<String, CharacterFact> charactersByAlias;

    private FactCatalog(Map<String, CharacterFact> charactersByCode,
                        Map<String, WeaponFact> weaponsByCode,
                        Map<String, CharacterFact> charactersByAlias) {
        this.charactersByCode = Map.copyOf(charactersByCode);
        this.weaponsByCode = Map.copyOf(weaponsByCode);
        this.charactersByAlias = Map.copyOf(charactersByAlias);
    }

    /** dataRoot 下期望有 characters/ 与 weapons/ 两个子目录；缺失目录视为空语料。 */
    public static FactCatalog load(Path dataRoot) {
        List<CharacterFact> characters = readJsonDir(dataRoot.resolve("characters"), CharacterFact.class);
        List<WeaponFact> weapons = readJsonDir(dataRoot.resolve("weapons"), WeaponFact.class);

        Map<String, CharacterFact> charMap = new LinkedHashMap<>();
        Map<String, CharacterFact> aliasMap = new HashMap<>();
        for (CharacterFact c : characters) {
            validateCharacter(c);
            if (charMap.putIfAbsent(c.code(), c) != null) {
                throw new IllegalArgumentException("重复角色 code: " + c.code());
            }
            for (String alias : aliasesOf(c.name(), c.aliases())) {
                CharacterFact prev = aliasMap.putIfAbsent(alias, c);
                if (prev != null && !prev.code().equals(c.code())) {
                    throw new IllegalArgumentException("角色别名冲突: " + alias
                            + " -> " + prev.code() + " / " + c.code());
                }
            }
        }

        Map<String, WeaponFact> weaponMap = new LinkedHashMap<>();
        for (WeaponFact w : weapons) {
            validateWeapon(w);
            if (weaponMap.putIfAbsent(w.code(), w) != null) {
                throw new IllegalArgumentException("重复武器 code: " + w.code());
            }
        }
        for (CharacterFact c : characters) {
            if (c.signatureWeapon() != null && !c.signatureWeapon().isBlank()
                    && !weaponMap.containsKey(c.signatureWeapon())) {
                throw new IllegalArgumentException("角色 " + c.code() + " 引用了不存在的专武: "
                        + c.signatureWeapon());
            }
        }
        return new FactCatalog(charMap, weaponMap, aliasMap);
    }

    private static <T> List<T> readJsonDir(Path dir, Class<T> type) {
        if (!Files.isDirectory(dir)) {
            return List.of();
        }
        try (Stream<Path> files = Files.list(dir)) {
            List<Path> sorted = files.filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().endsWith(".json"))
                    .sorted(Comparator.comparing(Path::toString))
                    .toList();
            List<T> result = new ArrayList<>();
            for (Path p : sorted) {
                try {
                    result.add(MAPPER.readValue(Files.readString(p, StandardCharsets.UTF_8), type));
                } catch (IOException e) {
                    throw new IllegalArgumentException("角色/武器 JSON 解析失败: " + p, e);
                }
            }
            return result;
        } catch (IOException e) {
            throw new IllegalStateException("读取语料目录失败: " + dir, e);
        }
    }

    private static void validateCharacter(CharacterFact c) {
        requireCode(c.code(), "角色 code");
        requireText(c.name(), "角色 name");
        requireText(c.sourceNote(), "角色 sourceNote");
        if (c.aliases() == null || c.aliases().isEmpty()) {
            throw new IllegalArgumentException("角色 " + c.code() + " 缺少 aliases");
        }
        requireChoice(c.element(), ELEMENTS, "角色 element");
        requireChoice(c.weaponType(), WEAPON_TYPES, "角色 weaponType");
        if (c.rarity() != 4 && c.rarity() != 5) {
            throw new IllegalArgumentException("角色 " + c.code() + " rarity 必须是 4 或 5");
        }
        validateVersionRange(c.code(), c.versionFrom(), c.versionTo());
        if (c.baseStats() == null) {
            throw new IllegalArgumentException("角色 " + c.code() + " 缺少 baseStats");
        }
        inRange(c.code() + ".hp90", c.baseStats().hp90(), 5000, 20000);
        inRange(c.code() + ".atk90", c.baseStats().atk90(), 100, 600);
        inRange(c.code() + ".def90", c.baseStats().def90(), 200, 1200);
        if (c.talents() == null) {
            throw new IllegalArgumentException("角色 " + c.code() + " 缺少 talents");
        }
        requireText(c.talents().normal(), " talents.normal");
        requireText(c.talents().skill(), " talents.skill");
        requireText(c.talents().burst(), " talents.burst");
        requireText(c.talents().mechanism(), " talents.mechanism");
        if (c.constellations() == null || c.constellations().isEmpty()) {
            throw new IllegalArgumentException("角色 " + c.code() + " 缺少 constellations");
        }
        Set<Integer> levels = new HashSet<>();
        for (CharacterFact.Constellation con : c.constellations()) {
            if (con == null || con.level() < 1 || con.level() > 6 || !levels.add(con.level())) {
                throw new IllegalArgumentException("角色 " + c.code() + " 命座等级非法或重复");
            }
            requireText(con.name(), "命座名");
            requireText(con.effect(), "命座效果");
        }
    }

    private static void validateWeapon(WeaponFact w) {
        requireCode(w.code(), "武器 code");
        requireText(w.name(), "武器 name");
        requireText(w.sourceNote(), "武器 sourceNote");
        if (w.aliases() == null || w.aliases().isEmpty()) {
            throw new IllegalArgumentException("武器 " + w.code() + " 缺少 aliases");
        }
        requireChoice(w.weaponType(), WEAPON_TYPES, "武器 weaponType");
        if (w.rarity() != 3 && w.rarity() != 4 && w.rarity() != 5) {
            throw new IllegalArgumentException("武器 " + w.code() + " rarity 必须是 3/4/5");
        }
        validateVersionRange(w.code(), w.versionFrom(), w.versionTo());
        if (w.stats90() == null || w.stats90().subStat() == null) {
            throw new IllegalArgumentException("武器 " + w.code() + " 缺少 stats90");
        }
        inRange(w.code() + ".atk90", w.stats90().atk90(), 100, 1000);
        if (w.stats90().subStatValue() <= 0) {
            throw new IllegalArgumentException("武器 " + w.code() + " subStatValue 必须 > 0");
        }
        requireText(w.passive(), "武器 passive");
    }

    private static void validateVersionRange(String code, String from, String to) {
        int fromNum = VersionCodec.toNum(from);
        if (to != null && VersionCodec.toNum(to) <= fromNum) {
            throw new IllegalArgumentException(code + " versionTo 必须大于 versionFrom，且 null 表示至今有效");
        }
    }

    private static List<String> aliasesOf(String name, List<String> aliases) {
        Set<String> set = new HashSet<>();
        set.add(name.trim());
        for (String a : aliases) {
            requireText(a, "alias");
            set.add(a.trim());
        }
        return List.copyOf(set);
    }

    private static void requireCode(String value, String label) {
        if (value == null || !CODE.matcher(value).matches()) {
            throw new IllegalArgumentException(label + " 非法（需大写字母/数字/下划线）: " + value);
        }
    }

    private static void requireText(String value, String label) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(label + " 不能为空");
        }
    }

    private static void requireChoice(String value, Set<String> allowed, String label) {
        if (value == null || !allowed.contains(value)) {
            throw new IllegalArgumentException(label + " 非法: " + value);
        }
    }

    private static void inRange(String label, int value, int min, int max) {
        if (value < min || value > max) {
            throw new IllegalArgumentException(label + " 超出合理范围 [" + min + "," + max + "]: " + value);
        }
    }

    /** [versionFrom, versionTo) 右开；versionTo=null 表示至今有效，与 SQL version_range 一致。 */
    /** 解析单份角色 JSON（供入库管线逐文件读取，沿用严格字段校验） */
    public static CharacterFact characterFromJson(String json) {
        try {
            CharacterFact c = MAPPER.readValue(json, CharacterFact.class);
            validateCharacter(c);
            return c;
        } catch (IOException e) {
            throw new IllegalArgumentException("角色 JSON 解析失败", e);
        }
    }

    /** 解析单份武器 JSON（供入库管线逐文件读取，沿用严格字段校验） */
    public static WeaponFact weaponFromJson(String json) {
        try {
            WeaponFact w = MAPPER.readValue(json, WeaponFact.class);
            validateWeapon(w);
            return w;
        } catch (IOException e) {
            throw new IllegalArgumentException("武器 JSON 解析失败", e);
        }
    }

    public static boolean active(String versionFrom, String versionTo, int versionNum) {
        int from = VersionCodec.toNum(versionFrom);
        int to = versionTo == null ? Integer.MAX_VALUE : VersionCodec.toNum(versionTo);
        return versionNum >= from && versionNum < to;
    }

    public boolean characterActive(CharacterFact c, int versionNum) {
        return active(c.versionFrom(), c.versionTo(), versionNum);
    }

    public boolean weaponActive(WeaponFact w, int versionNum) {
        return active(w.versionFrom(), w.versionTo(), versionNum);
    }

    public List<CharacterFact> characters() {
        return List.copyOf(charactersByCode.values());
    }

    public List<WeaponFact> weapons() {
        return List.copyOf(weaponsByCode.values());
    }

    public CharacterFact character(String code) {
        return code == null ? null : charactersByCode.get(code.trim().toUpperCase());
    }

    public WeaponFact weapon(String code) {
        return code == null ? null : weaponsByCode.get(code.trim().toUpperCase());
    }

    public CharacterFact characterByAlias(String mention, int versionNum) {
        if (mention == null || mention.isBlank()) {
            return null;
        }
        CharacterFact c = charactersByAlias.get(mention.trim());
        if (c == null) {
            c = character(mention);
        }
        return c != null && characterActive(c, versionNum) ? c : null;
    }

    public Map<String, CharacterFact> aliasIndex() {
        return charactersByAlias;
    }
}
