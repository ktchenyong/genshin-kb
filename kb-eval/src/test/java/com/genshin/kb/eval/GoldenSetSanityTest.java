package com.genshin.kb.eval;

import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

class GoldenSetSanityTest {

    @Test
    void goldenSetHasFiftyUniqueCasesWithExpectedMix() {
        var cases = new GoldenSetRunner().load();
        assertThat(cases).hasSize(50);
        assertThat(cases.stream().map(c -> (String) c.get("id")).distinct().count()).isEqualTo(50);
        assertThat(cases).allSatisfy(c -> {
            assertThat((String) c.get("question")).isNotBlank();
            assertThat((String) c.get("type")).isNotBlank();
        });

        Map<String, Long> counts = cases.stream()
                .collect(Collectors.groupingBy(c -> (String) c.get("type"), Collectors.counting()));
        assertThat(counts.get("FACT")).isEqualTo(15L);
        assertThat(counts.get("NUMERIC")).isEqualTo(10L);
        assertThat(counts.get("MECHANISM")).isEqualTo(10L);
        assertThat(counts.get("VERSION_DIFF")).isEqualTo(8L);
        assertThat(counts.get("REFUSAL")).isEqualTo(7L);
    }

    @Test
    void everyCaseCarriesVersionOrRefusalFlag() {
        assertThat(new GoldenSetRunner().load()).allSatisfy(c -> {
            boolean hasVersion = c.containsKey("expectVersion") || c.containsKey("expectVersions");
            boolean isRefusal = Boolean.TRUE.equals(c.get("expectRefusal"));
            assertThat(hasVersion || isRefusal)
                    .as("case %s 必须带 expectVersion/expectVersions 或 expectRefusal", c.get("id"))
                    .isTrue();
        });
    }
}
