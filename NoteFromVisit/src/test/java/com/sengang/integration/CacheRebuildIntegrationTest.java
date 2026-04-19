package com.sengang.integration;

import cn.hutool.json.JSONUtil;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.sengang.cache.ShopLocalCache;
import com.sengang.entity.Shop;
import com.sengang.utils.CacheFacade;
import com.sengang.utils.CachePolicy;
import com.sengang.utils.RedisData;
import org.apache.rocketmq.client.producer.SendCallback;
import org.apache.rocketmq.spring.core.RocketMQTemplate;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.messaging.Message;
import org.springframework.test.util.ReflectionTestUtils;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.utility.DockerImageName;

import java.time.LocalDateTime;
import java.util.concurrent.atomic.AtomicInteger;

import static com.sengang.utils.RedisConstants.CACHE_SHOP_KEY;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * 嵌入式 Redis 集成测试 (D-14)
 * <p>
 * 使用 Testcontainers 提供真实 Redis 读写环境，验证逻辑过期、缓存重建、缓存穿透等场景。
 * 需要 Docker 环境运行；Docker 不可用时测试会被自动跳过。
 */
class CacheRebuildIntegrationTest {

    private static GenericContainer<?> redis;
    private static StringRedisTemplate stringRedisTemplate;
    private static boolean redisAvailable = false;

    @BeforeAll
    static void startRedis() {
        try {
            // 检查 Docker 是否可用
            GenericContainer<?> testContainer = new GenericContainer<>(
                DockerImageName.parse("hello-world"))
                .withStartupAttempts(1);
            testContainer.start();
            testContainer.stop();

            // Docker 可用，启动 Redis
            redis = new GenericContainer<>(DockerImageName.parse("redis:6-alpine"))
                .withExposedPorts(6379);
            redis.start();
            redisAvailable = true;

            // 配置真实的 Redis 连接
            String host = redis.getHost();
            int port = redis.getMappedPort(6379);

            RedisStandaloneConfiguration config =
                new RedisStandaloneConfiguration(host, port);
            LettuceConnectionFactory factory =
                new LettuceConnectionFactory(config);
            factory.afterPropertiesSet();

            stringRedisTemplate = new StringRedisTemplate(factory);
        } catch (Exception e) {
            // Docker 不可用，测试将被跳过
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

        // 初始化 CacheFacade
        cacheFacade = new CacheFacade();
        ReflectionTestUtils.setField(
            cacheFacade, "stringRedisTemplate", stringRedisTemplate);

        // Mock MQ helper
        rocketMQTemplate = mock(RocketMQTemplate.class);
        ReflectionTestUtils.setField(
            cacheFacade, "rocketMQTemplate", rocketMQTemplate);

        // 初始化本地缓存
        shopLocalCache = new ShopLocalCache();
        com.github.benmanes.caffeine.cache.Cache<Long, Shop> caffeineCache = Caffeine.newBuilder().build();
        ReflectionTestUtils.setField(shopLocalCache, "localCache", caffeineCache);
    }

    /**
     * Test 1: 嵌入式 Redis 环境下逻辑过期返回旧值 (D-01, D-14)
     */
    @Test
    void shouldReturnStaleDataWhenLogicallyExpired() {
        assumeTrue(redisAvailable, "Docker not available, skipping integration test");

        // Given: Redis 中存在已过期的数据 (D-01 真实读写验证)
        Shop shop = buildShop(100L, "stale-shop");
        RedisData redisData = new RedisData();
        redisData.setData(shop);
        redisData.setExpireTime(LocalDateTime.now().minusHours(1)); // 已过期
        String json = JSONUtil.toJsonStr(redisData);
        stringRedisTemplate.opsForValue().set(CACHE_SHOP_KEY + 100L, json);

        CachePolicy<Shop, Long> policy = buildPolicy();

        // When
        Shop result = cacheFacade.getWithLogicalExpire(shopLocalCache, policy, 100L);

        // Then: 返回旧值 (真实 Redis 读取，非 Mock)
        assertNotNull(result);
        assertEquals("stale-shop", result.getName());
        // 发送 MQ 重建消息 (D-02)
        verify(rocketMQTemplate).asyncSend(anyString(), any(Message.class), any(SendCallback.class));
    }

    /**
     * Test 2: 嵌入式 Redis 环境下异步重建写入新值 (D-14)
     */
    @Test
    void shouldWriteNewDataAfterRebuild() {
        assumeTrue(redisAvailable, "Docker not available, skipping integration test");

        // Given: Redis 中无数据
        AtomicInteger dbCallCount = new AtomicInteger(0);

        CachePolicy<Shop, Long> policy = CachePolicy.<Shop, Long>builder()
            .keyPrefix(CACHE_SHOP_KEY)
            .type(Shop.class)
            .logicalExpireSeconds(1800L)
            .dbFallback(id -> {
                dbCallCount.incrementAndGet();
                return buildShop(200L, "new-shop");
            })
            .localCacheName("shopLocalCache")
            .build();

        // When: 回源 DB
        Shop result = cacheFacade.getWithLogicalExpire(shopLocalCache, policy, 200L);

        // Then: 真实写入 Redis (D-14)
        assertNotNull(result);
        assertEquals("new-shop", result.getName());
        assertEquals(1, dbCallCount.get());

        // 验证 Redis 中确实存在数据 (真实读写)
        String storedJson = stringRedisTemplate.opsForValue().get(CACHE_SHOP_KEY + 200L);
        assertNotNull(storedJson);
        assertTrue(storedJson.contains("new-shop"));
    }

    /**
     * Test 3: 嵌入式 Redis 环境下缓存穿透返回 null (D-14)
     */
    @Test
    void shouldReturnNullOnCachePenetration() {
        assumeTrue(redisAvailable, "Docker not available, skipping integration test");

        // Given: DB 返回 null
        CachePolicy<Shop, Long> policy = CachePolicy.<Shop, Long>builder()
            .keyPrefix(CACHE_SHOP_KEY)
            .type(Shop.class)
            .logicalExpireSeconds(1800L)
            .dbFallback(id -> null)
            .localCacheName("shopLocalCache")
            .build();

        // When
        Shop result = cacheFacade.getWithLogicalExpire(shopLocalCache, policy, 300L);

        // Then: 返回 null，Redis 中有空值缓存
        assertNull(result);

        // 验证空值缓存 (真实写入)
        String stored = stringRedisTemplate.opsForValue().get(CACHE_SHOP_KEY + 300L);
        assertNotNull(stored); // 空值缓存也是真实写入
    }

    private Shop buildShop(Long id, String name) {
        Shop shop = new Shop();
        shop.setId(id);
        shop.setName(name);
        return shop;
    }

    private CachePolicy<Shop, Long> buildPolicy() {
        return CachePolicy.<Shop, Long>builder()
            .keyPrefix(CACHE_SHOP_KEY)
            .type(Shop.class)
            .logicalExpireSeconds(1800L)
            .dbFallback(id -> null)
            .localCacheName("shopLocalCache")
            .build();
    }
}