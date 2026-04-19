package com.sengang.cache;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

import java.time.LocalDateTime;

class CacheRecordTest {

    @Test
    void testCacheRecordFields() {
        // Test 2: CacheRecord 包含 data 和 expireTime 字段，支持泛型
        LocalDateTime expireTime = LocalDateTime.now().plusMinutes(30);
        CacheRecord<String> record = new CacheRecord<>();
        record.setData("test-data");
        record.setExpireTime(expireTime);

        assertEquals("test-data", record.getData());
        assertEquals(expireTime, record.getExpireTime());
    }

    @Test
    void testCacheRecordStaticFactory() {
        LocalDateTime expireTime = LocalDateTime.now().plusMinutes(30);
        CacheRecord<Integer> record = CacheRecord.of(42, expireTime);

        assertEquals(42, record.getData());
        assertEquals(expireTime, record.getExpireTime());
    }
}
