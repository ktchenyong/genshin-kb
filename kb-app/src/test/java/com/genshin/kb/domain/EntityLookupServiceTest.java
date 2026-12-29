package com.genshin.kb.domain;

import com.genshin.kb.fact.FactCatalog;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class EntityLookupServiceTest {
    private static final Path DATA_ROOT = Files.isDirectory(Path.of("data/characters"))
            ? Path.of("data") : Path.of("../data");

    private final EntityLookupService service = new EntityLookupService(FactCatalog.load(DATA_ROOT));

    @Test
    void resolvesAliasWithVersionRange() {
        var hit = service.lookup("水神", 703);
        assertThat(hit).isPresent();
        assertThat(hit.get().code()).isEqualTo("FURINA");
        assertThat(hit.get().name()).isEqualTo("芙宁娜");
        assertThat(hit.get().displayElement()).isEqualTo("水");
        assertThat(hit.get().signatureWeapon()).isEqualTo("SPLENDOR_OF_TRANQUIL_WATERS");
        assertThat(hit.get().source()).isEqualTo("CATALOG");

        assertThat(service.lookup("水神", 401)).isEmpty(); // 4.2 前无该角色
        assertThat(service.lookup("水神", 402)).isPresent(); // 4.2 起生效（右开下界）
        assertThat(service.lookup("水神", 704)).isPresent(); // versionTo=null 至今有效
        assertThat(service.lookup("不存在的角色", 703)).isEmpty();
        assertThat(service.canonicalName("水神")).isEqualTo("芙宁娜");
    }
}
