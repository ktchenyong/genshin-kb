package com.genshin.kb.guide;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GuideCatalogTest {

    private static final String VALID = """
            ---
            title: 芙宁娜气氛值机制
            version_from: "4.2"
            version_to: null
            mentions_versions: ["4.2", "7.3"]
            trust_level: 3
            entities: ["FURINA"]
            tags: ["气氛值", "元素爆发"]
            ---
            ## 气氛值积累
            芙宁娜施放元素爆发后进入普世欢腾状态，全场角色生命值变动会积累气氛值。
            ## 气氛值消耗
            气氛值达到满层后，元素爆发提供的伤害加成与治疗加成达到最高档位。
            """;

    @Test
    void parsesValidGuideAndSplitsChunks(@TempDir Path root) throws IOException {
        Files.writeString(root.resolve("furina.md"), VALID, StandardCharsets.UTF_8);
        var docs = GuideCatalog.load(root);
        assertThat(docs).hasSize(1);
        GuideDoc doc = docs.get(0);
        assertThat(doc.title()).isEqualTo("芙宁娜气氛值机制");
        assertThat(doc.versionFrom()).isEqualTo("4.2");
        assertThat(doc.versionTo()).isNull();
        assertThat(doc.mentionsVersions()).containsExactly("4.2", "7.3");
        assertThat(doc.trustLevel()).isEqualTo(3);
        assertThat(doc.entities()).containsExactly("FURINA");
        assertThat(doc.chunks()).hasSize(2);
        assertThat(doc.chunks().get(0).headingPath()).contains("气氛值积累");
        assertThat(doc.chunks().get(1).chunkIndex()).isEqualTo(1);
    }

    @Test
    void rejectsInvertedVersionRange(@TempDir Path root) throws IOException {
        Files.writeString(root.resolve("bad.md"), VALID.replace("version_to: null", "version_to: \"4.0\""),
                StandardCharsets.UTF_8);
        assertThatThrownBy(() -> GuideCatalog.load(root))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("version_to 早于 version_from");
    }

    @Test
    void rejectsMalformedVersionAndMissingMentions(@TempDir Path root) throws IOException {
        Files.writeString(root.resolve("bad.md"), VALID.replace("mentions_versions: [\"4.2\", \"7.3\"]",
                "mentions_versions: [\"7.3.1\"]"), StandardCharsets.UTF_8);
        assertThatThrownBy(() -> GuideCatalog.load(root))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("bad version");
    }

    @Test
    void rejectsMissingFrontMatter(@TempDir Path root) throws IOException {
        Files.writeString(root.resolve("bad.md"), "# 没有 front matter\n随便写点内容够长即可。",
                StandardCharsets.UTF_8);
        assertThatThrownBy(() -> GuideCatalog.load(root))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("缺少 front matter");
    }

    @Test
    void bundledGuideCorpusIsWithinPlannedSizeAndValid() {
        Path root = Files.isDirectory(Path.of("data/guides")) ? Path.of("data/guides") : Path.of("../data/guides");
        var docs = GuideCatalog.load(root);
        assertThat(docs).hasSizeBetween(60, 80);
        assertThat(docs).allSatisfy(d -> {
            assertThat(d.versionTo()).isNull();
            assertThat(d.chunks()).isNotEmpty();
        });
    }
}
