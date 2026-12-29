package com.genshin.kb.fact;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.nio.file.Files;
import java.nio.file.Path;

/** 把手写 T0 语料挂载为 Spring Bean；兼容项目根 / kb-app 模块两种工作目录。 */
@Configuration
public class FactCatalogConfig {

    @Bean
    public FactCatalog factCatalog() {
        Path root = Path.of("data");
        if (!Files.isDirectory(root.resolve("characters")) && Files.isDirectory(Path.of("../data/characters"))) {
            root = Path.of("../data");
        }
        return FactCatalog.load(root);
    }
}
