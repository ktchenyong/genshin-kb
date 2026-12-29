package com.genshin.kb.domain;

import com.genshin.kb.fact.FactCatalog;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BuildCalculatorTest {
    private static final Path DATA_ROOT = Files.isDirectory(Path.of("data/characters"))
            ? Path.of("data") : Path.of("../data");

    private final BuildCalculator calculator = new BuildCalculator(FactCatalog.load(DATA_ROOT));

    @Test
    void computesFurinaWithSignatureWeapon() {
        var stats = calculator.calculate("FURINA", "SPLENDOR_OF_TRANQUIL_WATERS", 90, 703);
        // 静水流涌之辉副属性为暴伤，不提供生命值白值/百分比，故基础生命值仍等于 Golden Set Q003 的 15307
        assertThat(stats.hp()).isEqualTo(15307);
        assertThat(stats.atk()).isEqualTo(786);   // 244 + 542
        assertThat(stats.def()).isEqualTo(696);
        assertThat(stats.critRate()).isEqualTo(5.0);
        assertThat(stats.critDmg()).isEqualTo(138.2); // 50 + 88.2
        assertThat(stats.basis()).hasSize(3);
    }

    @Test
    void rejectsUnsupportedLevelAndInvalidVersion() {
        assertThatThrownBy(() -> calculator.calculate("FURINA", "SPLENDOR_OF_TRANQUIL_WATERS", 80, 703))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("仅支持 90 级");
        assertThatThrownBy(() -> calculator.calculate("FURINA", "SPLENDOR_OF_TRANQUIL_WATERS", 90, 401))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("未实装");
    }

    @Test
    void rejectsWeaponTypeMismatch(@TempDir Path root) throws IOException {
        Path chars = Files.createDirectories(root.resolve("characters"));
        Path weapons = Files.createDirectories(root.resolve("weapons"));
        write(chars.resolve("SWORD_USER.json"), """
                {"code":"SWORD_USER","name":"剑士","aliases":["剑士"],"element":"HYDRO",
                 "weaponType":"SWORD","rarity":5,"versionFrom":"4.0","versionTo":null,
                 "baseStats":{"hp90":10000,"atk90":300,"def90":600},
                 "talents":{"normal":"a","skill":"b","burst":"c","mechanism":"d"},
                 "constellations":[{"level":2,"name":"n","effect":"e"}],
                 "signatureWeapon":"HP_SWORD","sourceNote":"synthetic test fixture"}
                """);
        write(weapons.resolve("BOW.json"), """
                {"code":"BOW","name":"测试弓","aliases":["测试弓"],"weaponType":"BOW",
                 "rarity":5,"versionFrom":"4.0","versionTo":null,
                 "stats90":{"atk90":500,"subStat":"CRIT_DMG","subStatValue":60.0},
                 "passive":"test","sourceNote":"synthetic test fixture"}
                """);
        write(weapons.resolve("HP_SWORD.json"), """
                {"code":"HP_SWORD","name":"测试剑","aliases":["测试剑"],"weaponType":"SWORD",
                 "rarity":5,"versionFrom":"4.0","versionTo":null,
                 "stats90":{"atk90":500,"subStat":"HP_PCT","subStatValue":20.0},
                 "passive":"test","sourceNote":"synthetic test fixture"}
                """);
        BuildCalculator calc = new BuildCalculator(FactCatalog.load(root));
        var stats = calc.calculate("SWORD_USER", "HP_SWORD", 90, 703);
        assertThat(stats.hp()).isEqualTo(12000); // 10000 * (1 + 20%)
        assertThat(stats.atk()).isEqualTo(800);  // 300 + 500
        assertThatThrownBy(() -> calc.calculate("SWORD_USER", "BOW", 90, 703))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("武器类型不匹配");
    }

    private static void write(Path path, String content) throws IOException {
        Files.writeString(path, content, StandardCharsets.UTF_8);
    }
}
