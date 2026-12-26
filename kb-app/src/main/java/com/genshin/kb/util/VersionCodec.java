package com.genshin.kb.util;

/**
 * 全项目唯一的版本号换算入口：major * 100 + minor（7.3 → 703，不是 730）。
 * JSON 加载器、SQL 参数与单测全部调用本方法，避免「不报错、只让区间过滤全空」的静默 bug。
 */
public final class VersionCodec {
    private VersionCodec() {
    }

    public static int toNum(String version) {
        if (version == null) {
            throw new IllegalArgumentException("bad version: null");
        }
        String[] p = version.trim().split("\\.");
        if (p.length != 2) {
            throw new IllegalArgumentException("bad version: " + version);
        }
        try {
            int major = Integer.parseInt(p[0]);
            int minor = Integer.parseInt(p[1]);
            if (major < 0 || minor < 0) {
                throw new IllegalArgumentException("bad version: " + version);
            }
            return major * 100 + minor;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("bad version: " + version, e);
        }
    }
}
