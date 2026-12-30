package com.genshin.kb.eval;

import java.nio.file.Files;
import java.nio.file.Path;

/** Maven  reactor 下工作目录可能是项目根或 kb-eval/，统一解析 data/ 目录。 */
final class EvalPaths {
    private EvalPaths() {
    }

    static Path resolveDataRoot() {
        for (String candidate : new String[]{"data", "../data", "kb-app/../data"}) {
            Path p = Path.of(candidate);
            if (Files.isDirectory(p.resolve("characters")) && Files.isDirectory(p.resolve("guides"))) {
                return p;
            }
        }
        throw new IllegalStateException("未找到语料目录 data/characters 与 data/guides，请在项目根目录或 kb-eval/ 下执行");
    }
}
