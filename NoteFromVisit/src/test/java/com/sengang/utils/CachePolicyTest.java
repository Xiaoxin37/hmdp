package com.sengang.utils;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

import java.util.function.Function;

class CachePolicyTest {

    @Test
    void testCachePolicyBuilder() {
        // Test 1: CachePolicy 可通过 Builder 构建，包含 keyPrefix、type、logicalExpireSeconds、dbFallback 字段
        Function<Long, String> dbFallback = id -> "test-" + id;

        CachePolicy<String, Long> policy = CachePolicy.<String, Long>builder()
                .keyPrefix("cache:test:")
                .type(String.class)
                .logicalExpireSeconds(30L)
                .dbFallback(dbFallback)
                .build();

        assertEquals("cache:test:", policy.getKeyPrefix());
        assertEquals(String.class, policy.getType());
        assertEquals(30L, policy.getLogicalExpireSeconds());
        assertNotNull(policy.getDbFallback());
        assertNull(policy.getIdExtractor());
        assertNull(policy.getLocalCacheName());
        assertNull(policy.getLockKeyPrefix());
    }

    @Test
    void testCachePolicyDefaultValues() {
        CachePolicy<String, Long> policy = CachePolicy.<String, Long>builder()
                .keyPrefix("cache:test:")
                .type(String.class)
                .build();

        assertEquals(2L, policy.getNullCacheTtlMinutes());
        assertEquals(30L, policy.getRedisTtlMinutes());
        assertEquals(10L, policy.getRedisTtlJitterMinutes());
    }
}
