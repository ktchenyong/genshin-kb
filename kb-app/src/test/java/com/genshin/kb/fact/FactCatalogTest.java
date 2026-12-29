package com.genshin.kb.fact;

import com.genshin.kb.domain.BuildCalculator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.util.Set;
import java.util.stream.Collectors;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FactCatalogTest {
    /** 在项目根跑 surefire 时 cwd=kb-app，故语料根目录是 ../data */
    private static final Path DATA_ROOT = Files.isDirectory(Path.of("data/characters"))
            ? Path.of("data") : Path.of("../data");

    @Test
    void loadsSampleCharacterAndWeapon() {
        FactCatalog catalog = FactCatalog.load(DATA_ROOT);
        CharacterFact furina = catalog.character("FURINA");
        assertThat(furina).isNotNull();
        assertThat(furina.name()).isEqualTo("芙宁娜");
        assertThat(furina.baseStats().hp90()).isEqualTo(15307);
        assertThat(catalog.characterByAlias("水神", 703)).isEqualTo(furina);
        assertThat(catalog.characterByAlias("水神", 401)).isNull(); // 4.2 前不存在
        assertThat(catalog.characterByAlias("芙宁娜", 704)).isEqualTo(furina); // versionTo=null 至今有效
        WeaponFact weapon = catalog.weapon(furina.signatureWeapon());
        assertThat(weapon).isNotNull();
        assertThat(weapon.stats90().atk90()).isEqualTo(542);
        assertThat(weapon.stats90().subStat()).isEqualTo(WeaponFact.StatKey.CRIT_DMG);
        assertThat(weapon.stats90().subStatValue()).isEqualTo(88.2);
    }

    @Test
    void coversGoldenSetEntitiesAndPinsNumericAnswers() {
        FactCatalog catalog = FactCatalog.load(DATA_ROOT);
        assertThat(catalog.characters()).hasSize(9);
        assertThat(catalog.weapons()).hasSize(9);
        assertThat(catalog.characters().stream().map(CharacterFact::code).collect(Collectors.toSet()))
                .isEqualTo(Set.of("FURINA", "ZHONGLI", "NEUVILLETTE", "YELAN", "XINGQIU",
                        "RAIDEN_SHOGUN", "NAHIDA", "KADEHARU_KAZUHA", "BENNETT"));

        // Golden Set NUMERIC 题与手写 JSON 同源锁定，改语料时若破坏标准答案会立即失败
        assertThat(catalog.character("FURINA").baseStats().hp90()).isEqualTo(15307); // Q003
        assertThat(catalog.character("FURINA").baseStats().def90()).isEqualTo(696);  // Q021
        assertThat(catalog.character("ZHONGLI").baseStats().hp90()).isEqualTo(14695); // Q024
        assertThat(catalog.character("NEUVILLETTE").baseStats().atk90()).isEqualTo(209); // Q025 无武器白值
        assertThat(catalog.character("XINGQIU").baseStats().hp90()).isEqualTo(10222); // Q030
        assertThat(catalog.character("XINGQIU").baseStats().def90()).isEqualTo(758);  // Q030

        var furinaBuild = new BuildCalculator(catalog)
                .calculate("FURINA", "SPLENDOR_OF_TRANQUIL_WATERS", 90, 703);
        assertThat(furinaBuild.hp()).isEqualTo(15307);   // Q003
        assertThat(furinaBuild.critDmg()).isEqualTo(138.2); // Q022
    }

    @Test
    void rejectsUnknownFieldAndBadVersionRange(@TempDir Path root) throws IOException {
        Path chars = Files.createDirectories(root.resolve("characters"));
        write(chars.resolve("BAD.json"), """
                {"code":"BAD","name":"测试","aliases":["测试"],"element":"HYDRO",
                 "weaponType":"SWORD","rarity":5,"versionFrom":"4.2","versionTo":null,
                 "baseStats":{"hp90":15307,"atk90":244,"def90":696},
                 "talents":{"normal":"a","skill":"b","burst":"c","mechanism":"d"},
                 "constellations":[{"level":2,"name":"n","effect":"e"}],
                 "signatureWeapon":null,"sourceNote":"test","typoField":1}
                """);
        assertThatThrownBy(() -> FactCatalog.load(root))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("解析失败");

        Files.delete(chars.resolve("BAD.json"));
        write(chars.resolve("BADVER.json"), """
                {"code":"BADVER","name":"测试","aliases":["测试"],"element":"HYDRO",
                 "weaponType":"SWORD","rarity":5,"versionFrom":"4.2","versionTo":"4.0",
                 "baseStats":{"hp90":15307,"atk90":244,"def90":696},
                 "talents":{"normal":"a","skill":"b","burst":"c","mechanism":"d"},
                 "constellations":[{"level":2,"name":"n","effect":"e"}],
                 "signatureWeapon":null,"sourceNote":"test"}
                """);
        assertThatThrownBy(() -> FactCatalog.load(root))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("versionTo 必须大于 versionFrom");
    }

    @Test
    void rejectsAliasConflictAndMissingSignatureWeapon(@TempDir Path root) throws IOException {
        Path chars = Files.createDirectories(root.resolve("characters"));
        Files.createDirectories(root.resolve("weapons"));
        baseCharacter(chars, "A.json", "AAA", "水神", "W_A");
        baseCharacter(chars, "B.json", "BBB", "水神", "W_B");
        assertThatThrownBy(() -> FactCatalog.load(root))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("别名冲突");

        Files.delete(chars.resolve("B.json"));
        assertThatThrownBy(() -> FactCatalog.load(root))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("不存在的专武");
    }

    private static void baseCharacter(Path chars, String file, String code, String alias, String weapon)
            throws IOException {
        write(chars.resolve(file), """
                {"code":"%s","name":"%s","aliases":["%s"],"element":"HYDRO",
                 "weaponType":"SWORD","rarity":5,"versionFrom":"4.2","versionTo":null,
                 "baseStats":{"hp90":15307,"atk90":244,"def90":696},
                 "talents":{"normal":"a","skill":"b","burst":"c","mechanism":"d"},
                 "constellations":[{"level":2,"name":"n","effect":"e"}],
                 "signatureWeapon":"%s","sourceNote":"test"}
                """.formatted(code, alias, alias, weapon));
    }

    private static void write(Path path, String content) throws IOException {
        Files.writeString(path, content, StandardCharsets.UTF_8);
    }
}
