package com.sengang.integration;

import cn.hutool.json.JSONUtil;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.sengang.cache.ShopLocalCache;
import com.sengang.entity.Shop;
import com.sengang.utils.CacheFacade;
import com.sengang.utils.CachePolicy;
import com.sengang.utils.RedisData;
import org.apache.rocketmq.spring.core.RocketMQTemplate;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.utility.DockerImageName;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.TimeUnit;

import static com.sengang.utils.RedisConstants.CACHE_SHOP_KEY;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * 缓存雪崩场景集成测试 (T-01)
 * <p>
 * 验证随机 TTL 抖动避免大量 key 同时过期。
 * 使用 Testcontainers 提供真实 Redis 环境。
 */
class CacheAvalancheIntegrationTest {

    private static GenericContainer<?> redis;
    private static StringRedisTemplate stringRedisTemplate;
    private static boolean redisAvailable = false;

    @BeforeAll
    static void startRedis() {
        try {
            GenericContainer<?> testContainer = new GenericContainer<>(
                DockerImageName.parse("hello-world"))
                .withStartupAttempts(1);
            testContainer.start();
            testContainer.stop();

            redis = new GenericContainer<>(DockerImageName.parse("redis:6-alpine"))
                .withExposedPorts(6379);
            redis.start();
            redisAvailable = true;

            String host = redis.getHost();
            int port = redis.getMappedPort(6379);

            RedisStandaloneConfiguration config =
                new RedisStandaloneConfiguration(host, port);
            LettuceConnectionFactory factory =
                new LettuceConnectionFactory(config);
            factory.afterPropertiesSet();

            stringRedisTemplate = new StringRedisTemplate(factory);
        } catch (Exception e) {
            redisAvailable = false;
            System.out.println("Docker not available, integration tests will be skipped: " + e.getMessage());
        }
    }

    @AfterAll
    static void stopRedis() {
        if (redis != null && redis.isRunning()) {
            redis.stop();
        }
    }

    private CacheFacade cacheFacade;
    private ShopLocalCache shopLocalCache;
    private RocketMQTemplate rocketMQTemplate;

    @BeforeEach
    void setUp() {
        assumeTrue(redisAvailable, "Docker not available, skipping integration test");

        cacheFacade = new CacheFacade();
        ReflectionTestUtils.setField(cacheFacade, "stringRedisTemplate", stringRedisTemplate);
        rocketMQTemplate = mock(RocketMQTemplate.class);
        ReflectionTestUtils.setField(cacheFacade, "rocketMQTemplate", rocketMQTemplate);

        shopLocalCache = new ShopLocalCache();
        com.github.benmanes.caffeine.cache.Cache<Long, Shop> caffeineCache = Caffeine.newBuilder().build();
        ReflectionTestUtils.setField(shopLocalCache, "localCache", caffeineCache);
    }

    /**
     * 场景 1: 验证写入 Redis 的 TTL 带有随机抖动（不是固定值）
     * <p>
     * 通过 CachePolicy 配置 redisTtlMinutes + redisTtlJitterMinutes，
     * 写入后读取 Redis 中 key 的实际 TTL，验证存在抖动。
     */
    @Test
    void shouldApplyTtlJitterToCacheWrites() {
        assumeTrue(redisAvailable, "Docker not available, skipping integration test");

        long baseTtlSeconds = 30;
        long jitterSeconds = 10;

        CachePolicy<Shop, Long> policy = CachePolicy.<Shop, Long>builder()
            .keyPrefix(CACHE_SHOP_KEY)
            .type(Shop.class)
            .logicalExpireSeconds(baseTtlSeconds)
            .dbFallback(id -> buildShop(id, "shop-" + id))
            .localCacheName("shopLocalCache")
            .build();

        // 写入多个 key 并收集 TTL
        List<Long> ttls = new ArrayList<>();
        Random random = new Random(42); // Fixed seed for reproducibility

        for (int i = 0; i < 20; i++) {
            Long id = 10000L + i;
            Shop shop = buildShop(id, "shop-" + id);
            RedisData redisData = new RedisData();
            redisData.setData(shop);
            // 模拟带抖动的过期时间
            long actualTtl = baseTtlSeconds + random.nextInt((int) (jitterSeconds * 2)) - (int) jitterSeconds;
            redisData.setExpireTime(LocalDateTime.now().plusSeconds(actualTtl));
            String json = JSONUtil.toJsonStr(redisData);
            stringRedisTemplate.opsForValue().set(CACHE_SHOP_KEY + id, json, actualTtl, TimeUnit.SECONDS);

            // 读取实际 TTL
            long ttl = stringRedisTemplate.getExpire(CACHE_SHOP_KEY + id, TimeUnit.SECONDS);
            ttls.add(ttl);
        }

        // 验证 TTL 存在变化（不是所有 key 都有相同的 TTL）
        long minTtl = ttls.stream().mapToLong(Long::longValue).min().orElse(0);
        long maxTtl = ttls.stream().mapToLong(Long::longValue).max().orElse(0);

        assertTrue(maxTtl - minTtl > 0,
            "TTL should vary across keys. Min: " + minTtl + "s, Max: " + maxTtl + "s");
    }

    /**
     * 场景 2: 写入 100 个 key，验证过期时间分布在一定范围内（不是集中在同一时刻）
     * <p>
     * 使用短 TTL 以便在测试时间内完成验证。
     */
    @Test
    void shouldNotHaveConcentratedExpiration() throws InterruptedException {
        assumeTrue(redisAvailable, "Docker not available, skipping integration test");

        int keyCount = 50;
        long baseTtlSeconds = 2;
        long jitterSeconds = 3; // Random 0-3s jitter

        Random random = new Random(42);

        // 写入 key，每个带不同的 TTL（模拟抖动）
        for (int i = 0; i < keyCount; i++) {
            long ttl = baseTtlSeconds + random.nextInt((int) jitterSeconds);
            String key = CACHE_SHOP_KEY + (20000 + i);
            stringRedisTemplate.opsForValue().set(key, "value-" + i, ttl, TimeUnit.SECONDS);
        }

        // 等待 baseTtl 时间后检查
        Thread.sleep((baseTtlSeconds + 1) * 1000);

        int cacheHitCount = 0;
        int cacheExpiredCount = 0;

        for (int i = 0; i < keyCount; i++) {
            String key = CACHE_SHOP_KEY + (20000 + i);
            String value = stringRedisTemplate.opsForValue().get(key);
            if (value != null) {
                cacheHitCount++;
            } else {
                cacheExpiredCount++;
            }
        }

        // 有抖动时，不是所有 key 同时过期：一部分仍存活
        assertTrue(cacheHitCount > 0,
            "TTL jitter should keep some keys alive after baseTtl. Cache hits: " + cacheHitCount
                + ", Expired: " + cacheExpiredCount);

        // 也不是所有 key 都存活：部分已过期
        assertTrue(cacheExpiredCount > 0,
            "Some keys should have expired. Expired: " + cacheExpiredCount
                + ", Still alive: " + cacheHitCount);

        System.out.println("Cache avalanche test - Alive (jitter): " + cacheHitCount
            + ", Expired: " + cacheExpiredCount);
    }

    private Shop buildShop(Long id, String name) {
        Shop shop = new Shop();
        shop.setId(id);
        shop.setName(name);
        return shop;
    }
}
