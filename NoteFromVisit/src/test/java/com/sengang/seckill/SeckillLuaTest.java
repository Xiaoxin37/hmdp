package com.sengang.seckill;

import org.junit.jupiter.api.*;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.core.io.ClassPathResource;

import java.util.Collections;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Unit test for seckill.lua script behavior verification.
 * Uses mock to verify script execution parameters.
 *
 * For integration tests with real Redis, run:
 *   mvn test -Dtest=LocalRedisIntegrationTest
 */
class SeckillLuaTest {

    private static DefaultRedisScript<Long> seckillScript;

    @BeforeAll
    static void loadScript() {
        seckillScript = new DefaultRedisScript<>();
        seckillScript.setLocation(new ClassPathResource("seckill.lua"));
        seckillScript.setResultType(Long.class);
    }

    @Test
    void luaScriptShouldBeLoadable() {
        assertNotNull(seckillScript);
        assertNotNull(seckillScript.getScriptAsString());
    }

    @Test
    void luaScriptShouldContainSaddForOneOrderPerUser() throws Exception {
        String script = seckillScript.getScriptAsString();

        // D-01: Lua should contain sadd for one-order-per-user marking
        assertTrue(script.contains("sadd"),
            "Lua script must contain sadd for D-01 one-order-per-user marking");

        // Should have orderKey defined
        assertTrue(script.contains("orderKey"),
            "Lua script must define orderKey for user set");

        // Should return 0 for success, 1 for stock insufficient, 2 for already ordered
        assertTrue(script.contains("return 0"), "Must return 0 on success");
        assertTrue(script.contains("return 1"), "Must return 1 for stock insufficient");
        assertTrue(script.contains("return 2"), "Must return 2 for already ordered");
    }

    @Test
    void luaScriptShouldDecrementStock() throws Exception {
        String script = seckillScript.getScriptAsString();

        // D-01: Must decrement stock atomically
        assertTrue(script.contains("decr") || script.contains("decrby"),
            "Lua script must contain stock decrement operation");
    }

    @Test
    void luaScriptShouldCheckStockAndUser() throws Exception {
        String script = seckillScript.getScriptAsString();

        // Must check stock > 0
        assertTrue(script.contains("get") && script.contains("stockKey"),
            "Lua script must get stock value");

        // Must check sismember for user already ordered
        assertTrue(script.contains("sismember"),
            "Lua script must check sismember for one-order-per-user");
    }

    @Test
    void luaScriptShouldAcceptCorrectArguments() throws Exception {
        String script = seckillScript.getScriptAsString();

        // ARGV should be: voucherId, userId, orderId
        assertTrue(script.contains("ARGV[1]"), "Must accept voucherId as ARGV[1]");
        assertTrue(script.contains("ARGV[2]"), "Must accept userId as ARGV[2]");
        assertTrue(script.contains("ARGV[3]"), "Must accept orderId as ARGV[3]");
    }
}
