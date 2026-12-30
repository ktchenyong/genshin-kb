package com.genshin.kb.guide;

import java.util.List;

/**
 * 手写攻略 Markdown 的强类型模型（§4.3 / §7.2）。
 * versionTo = null 表示至今有效；mentionsVersions 专供跨版本对比题，不参与有效期上界。
 */
public record GuideDoc(
        String sourceFile,
        String title,
        String versionFrom,
        String versionTo,
        List<String> mentionsVersions,
        int trustLevel,
        List<String> entities,
        List<String> tags,
        List<GuideChunk> chunks
) {
    public record GuideChunk(int chunkIndex, String headingPath, String content) {
    }
}
