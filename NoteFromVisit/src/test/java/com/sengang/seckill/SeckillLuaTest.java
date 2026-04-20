package com.sengang.seckill;

import org.junit.jupiter.api.*;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.core.io.ClassPathResource;

import java.util.Collections;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Unit test for seckill.lua script (SECK-01)
 * <p>
 * Tests the atomic Lua script for stock deduction and one-order-per-user check.
 * Uses Testcontainers for Redis when Docker is available, otherwise skips tests.
 *
 * Test cases:
 * 1. Stock is 0 -> return 1 (stock insufficient)
 * 2. User already in set -> return 2 (user already ordered)
 * 3. Success -> return 0, stock decremented, userId added to set
 */
class SeckillLuaTest {

    private static org.testcontainers.containers.GenericContainer<?> redis;
    private static StringRedisTemplate stringRedisTemplate;
    private static boolean redisAvailable = false;
    private static DefaultRedisScript<Long> seckillScript;

    private static final String STOCK_KEY_PREFIX = "seckill:stock:";
    private static final String ORDER_KEY_PREFIX = "seckill:order:";

    @BeforeAll
    static void startRedis() {
        try {
            // Check if Docker is available
            org.testcontainers.containers.GenericContainer<?> testContainer =
                new org.testcontainers.containers.GenericContainer<>(
                    org.testcontainers.utility.DockerImageName.parse("hello-world"))
                    .withStartupAttempts(1);
            testContainer.start();
            testContainer.stop();

            // Docker available, start Redis
            redis = new org.testcontainers.containers.GenericContainer<>(
                org.testcontainers.utility.DockerImageName.parse("redis:6-alpine"))
                .withExposedPorts(6379);
            redis.start();
            redisAvailable = true;

            // Configure real Redis connection
            String host = redis.getHost();
            int port = redis.getMappedPort(6379);

            RedisStandaloneConfiguration config = new RedisStandaloneConfiguration(host, port);
            LettuceConnectionFactory factory = new LettuceConnectionFactory(config);
            factory.afterPropertiesSet();

            stringRedisTemplate = new StringRedisTemplate(factory);

            // Load Lua script
            seckillScript = new DefaultRedisScript<>();
            seckillScript.setLocation(new ClassPathResource("seckill.lua"));
            seckillScript.setResultType(Long.class);

        } catch (Exception e) {
            redisAvailable = false;
            System.out.println("Docker not available, tests will be skipped: " + e.getMessage());
        }
    }

    @AfterAll
    static void stopRedis() {
        if (redis != null && redis.isRunning()) {
            redis.stop();
        }
    }

    @BeforeEach
    void setUp() {
        assumeTrue(redisAvailable, "Docker not available, skipping test");
        // Clear test data before each test
        stringRedisTemplate.getConnectionFactory().getConnection().flushAll();
    }

    /**
     * Test 1: Stock is 0 -> return 1 (stock insufficient)
     */
    @Test
    void shouldReturnOneWhenStockIsZero() {
        assumeTrue(redisAvailable, "Docker not available, skipping test");

        // Given: Stock is 0
        String voucherId = "1001";
        String userId = "user123";
        String orderId = "order123";
        String stockKey = STOCK_KEY_PREFIX + voucherId;

        stringRedisTemplate.opsForValue().set(stockKey, "0");

        // When: Execute Lua script
        Long result = stringRedisTemplate.execute(
            seckillScript,
            Collections.emptyList(),
            voucherId, userId, orderId
        );

        // Then: Return 1 (stock insufficient)
        assertEquals(1L, result);
    }

    /**
     * Test 2: User already in set -> return 2 (user already ordered)
     */
    @Test
    void shouldReturnTwoWhenUserAlreadyOrdered() {
        assumeTrue(redisAvailable, "Docker not available, skipping test");

        // Given: Stock > 0, user already in set
        String voucherId = "1002";
        String userId = "user456";
        String orderId = "order456";
        String stockKey = STOCK_KEY_PREFIX + voucherId;
        String orderKey = ORDER_KEY_PREFIX + voucherId;

        stringRedisTemplate.opsForValue().set(stockKey, "10");
        stringRedisTemplate.opsForSet().add(orderKey, userId);

        // When: Execute Lua script
        Long result = stringRedisTemplate.execute(
            seckillScript,
            Collections.emptyList(),
            voucherId, userId, orderId
        );

        // Then: Return 2 (user already ordered)
        assertEquals(2L, result);
    }

    /**
     * Test 3: Success -> return 0, stock decremented, userId added to set
     */
    @Test
    void shouldReturnZeroAndDecrementStockAndAddUserOnSuccess() {
        assumeTrue(redisAvailable, "Docker not available, skipping test");

        // Given: Stock > 0, user not in set
        String voucherId = "1003";
        String userId = "user789";
        String orderId = "order789";
        String stockKey = STOCK_KEY_PREFIX + voucherId;
        String orderKey = ORDER_KEY_PREFIX + voucherId;

        stringRedisTemplate.opsForValue().set(stockKey, "10");

        // When: Execute Lua script
        Long result = stringRedisTemplate.execute(
            seckillScript,
            Collections.emptyList(),
            voucherId, userId, orderId
        );

        // Then: Return 0 (success)
        assertEquals(0L, result);

        // And: Stock decremented by 1
        String stockAfter = stringRedisTemplate.opsForValue().get(stockKey);
        assertEquals("9", stockAfter);

        // And: userId added to set (D-01: one-order-per-user mark)
        Boolean isMember = stringRedisTemplate.opsForSet().isMember(orderKey, userId);
        assertTrue(isMember, "userId should be added to order set (D-01 sadd)");
    }
}
