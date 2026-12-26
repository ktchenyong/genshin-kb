package com.genshin.kb.util;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VersionCodecTest {

    @Test
    void convertsMajorMinorToInteger() {
        assertEquals(703, VersionCodec.toNum("7.3"));
        assertEquals(400, VersionCodec.toNum("4.0"));
        assertEquals(1000, VersionCodec.toNum("10.0"));
        assertTrue(VersionCodec.toNum("10.0") > VersionCodec.toNum("7.3"));
    }

    @Test
    void rejectsMalformedVersions() {
        assertThrows(IllegalArgumentException.class, () -> VersionCodec.toNum(null));
        assertThrows(IllegalArgumentException.class, () -> VersionCodec.toNum(""));
        assertThrows(IllegalArgumentException.class, () -> VersionCodec.toNum("  "));
        assertThrows(IllegalArgumentException.class, () -> VersionCodec.toNum("7"));
        assertThrows(IllegalArgumentException.class, () -> VersionCodec.toNum("v7.3"));
        assertThrows(IllegalArgumentException.class, () -> VersionCodec.toNum("7.3.1"));
        assertThrows(IllegalArgumentException.class, () -> VersionCodec.toNum("7.-1"));
        assertThrows(IllegalArgumentException.class, () -> VersionCodec.toNum("a.b"));
    }
}
