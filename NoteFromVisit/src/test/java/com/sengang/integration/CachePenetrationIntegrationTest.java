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

import java.util.concurrent.atomic.AtomicInteger;

import static com.sengang.utils.RedisConstants.CACHE_SHOP_KEY;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * 缓存穿透场景集成测试 (T-01)
 * <p>
 * 验证不存在的商户查询被空值缓存挡住，减少数据库穿透。
 * 使用 Testcontainers 提供真实 Redis 环境，不用 Mock。
 */
class CachePenetrationIntegrationTest {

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
     * 场景 1: DB 返回 null 时写入空值缓存，后续查询不再回源 DB
     */
    @Test
    void shouldCacheNullValueForNonExistentKey() {
        assumeTrue(redisAvailable, "Docker not available, skipping integration test");

        AtomicInteger dbCallCount = new AtomicInteger(0);

        CachePolicy<Shop, Long> policy = CachePolicy.<Shop, Long>builder()
            .keyPrefix(CACHE_SHOP_KEY)
            .type(Shop.class)
            .logicalExpireSeconds(1800L)
            .dbFallback(id -> {
                dbCallCount.incrementAndGet();
                return null;
            })
            .localCacheName("shopLocalCache")
            .build();

        // 第一次查询：DB 被调用，返回 null
        Shop result1 = cacheFacade.getWithLogicalExpire(shopLocalCache, policy, 99990L);
        assertNull(result1);
        assertEquals(1, dbCallCount.get());

        // 验证 Redis 中写入了空值缓存
        String stored = stringRedisTemplate.opsForValue().get(CACHE_SHOP_KEY + 99990L);
        assertNotNull(stored);

        // 第二次查询：不应再回源 DB
        Shop result2 = cacheFacade.getWithLogicalExpire(shopLocalCache, policy, 99990L);
        assertNull(result2);
        assertEquals(1, dbCallCount.get(), "DB should not be called again for null-cached key");
    }

    /**
     * 场景 2: 连续 3 次查询不存在的 key，DB fallback 只被调用 1 次
     */
    @Test
    void shouldNotHitDbOnRepeatedNullCache() {
        assumeTrue(redisAvailable, "Docker not available, skipping integration test");

        AtomicInteger dbCallCount = new AtomicInteger(0);

        CachePolicy<Shop, Long> policy = CachePolicy.<Shop, Long>builder()
            .keyPrefix(CACHE_SHOP_KEY)
            .type(Shop.class)
            .logicalExpireSeconds(1800L)
            .dbFallback(id -> {
                dbCallCount.incrementAndGet();
                return null;
            })
            .localCacheName("shopLocalCache")
            .build();

        // 连续 3 次查询
        for (int i = 0; i < 3; i++) {
            Shop result = cacheFacade.getWithLogicalExpire(shopLocalCache, policy, 99991L);
            assertNull(result);
        }

        // DB 只被调用 1 次
        assertEquals(1, dbCallCount.get(), "DB should be called exactly once for repeated null queries");
    }

    /**
     * 场景 3: 空值缓存按 TTL 过期后，DB fallback 再次被调用
     */
    @Test
    void shouldRespectNullCacheTtl() throws InterruptedException {
        assumeTrue(redisAvailable, "Docker not available, skipping integration test");

        AtomicInteger dbCallCount = new AtomicInteger(0);

        // 使用短 TTL (2 秒) 以便在测试中验证过期
        CachePolicy<Shop, Long> policy = CachePolicy.<Shop, Long>builder()
            .keyPrefix(CACHE_SHOP_KEY)
            .type(Shop.class)
            .logicalExpireSeconds(2L)
            .dbFallback(id -> {
                dbCallCount.incrementAndGet();
                return null;
            })
            .localCacheName("shopLocalCache")
            .build();

        // 第一次查询：DB 被调用
        Shop result1 = cacheFacade.getWithLogicalExpire(shopLocalCache, policy, 99992L);
        assertNull(result1);
        assertEquals(1, dbCallCount.get());

        // 等待 TTL 过期
        Thread.sleep(3000);

        // 第二次查询：TTL 已过期，DB 应再次被调用
        Shop result2 = cacheFacade.getWithLogicalExpire(shopLocalCache, policy, 99992L);
        assertNull(result2);
        assertEquals(2, dbCallCount.get(), "DB should be called again after null cache TTL expires");
    }

    private Shop buildShop(Long id, String name) {
        Shop shop = new Shop();
        shop.setId(id);
        shop.setName(name);
        return shop;
    }
}
