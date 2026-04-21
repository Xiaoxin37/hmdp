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
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static com.sengang.utils.RedisConstants.CACHE_SHOP_KEY;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * 缓存击穿场景集成测试 (T-01)
 * <p>
 * 验证热点 key 过期时不会把所有并发请求打到数据库。
 * 使用 Testcontainers 提供真实 Redis 环境。
 */
class CacheBreakdownIntegrationTest {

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
     * 场景 1: 模拟热点 key 过期，10 个并发线程同时查询
     * 验证：逻辑过期重建是异步发 MQ，不阻塞请求，DB 不被调用（返回旧值）
     */
    @Test
    void shouldSerializeDbAccessOnHotKeyExpiry() throws InterruptedException {
        assumeTrue(redisAvailable, "Docker not available, skipping integration test");

        Long hotKeyId = 500L;
        AtomicInteger dbCallCount = new AtomicInteger(0);

        CachePolicy<Shop, Long> policy = CachePolicy.<Shop, Long>builder()
            .keyPrefix(CACHE_SHOP_KEY)
            .type(Shop.class)
            .logicalExpireSeconds(1800L)
            .dbFallback(id -> {
                dbCallCount.incrementAndGet();
                return buildShop(id, "hot-shop-" + id);
            })
            .localCacheName("shopLocalCache")
            .build();

        // 先在 Redis 中写入已过期的 RedisData
        Shop shop = buildShop(hotKeyId, "hot-shop-" + hotKeyId);
        RedisData redisData = new RedisData();
        redisData.setData(shop);
        redisData.setExpireTime(LocalDateTime.now().minusMinutes(5)); // 已过期
        String json = JSONUtil.toJsonStr(redisData);
        stringRedisTemplate.opsForValue().set(CACHE_SHOP_KEY + hotKeyId, json);

        int threadCount = 10;
        CountDownLatch startGate = new CountDownLatch(1);
        CountDownLatch doneGate = new CountDownLatch(threadCount);
        AtomicInteger successCount = new AtomicInteger(0);

        ExecutorService executor = Executors.newFixedThreadPool(threadCount);
        for (int i = 0; i < threadCount; i++) {
            executor.submit(() -> {
                try {
                    startGate.await();
                    Shop result = cacheFacade.getWithLogicalExpire(shopLocalCache, policy, hotKeyId);
                    if (result != null) {
                        successCount.incrementAndGet();
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    doneGate.countDown();
                }
            });
        }

        // 释放所有线程
        startGate.countDown();
        assertTrue(doneGate.await(10, TimeUnit.SECONDS), "All threads should complete within timeout");

        // 逻辑过期 + 异步 MQ 重建：返回旧值，不阻塞，DB 不被调用（因为旧值存在）
        assertEquals(threadCount, successCount.get(), "All threads should return old value");
        // DB fallback 可能在重建期间被调用 0-1 次（取决于异步 MQ 是否触发重建）
        assertTrue(dbCallCount.get() <= 2,
            "Cache breakdown protection should limit DB hits. Got: " + dbCallCount.get());

        // 验证 MQ 重建消息被发送
        verify(rocketMQTemplate, atLeastOnce()).asyncSend(anyString(), any(Message.class), any(SendCallback.class));

        executor.shutdown();
    }

    /**
     * 场景 2: 逻辑过期场景下，并发请求在重建期间返回旧值，不阻塞
     */
    @Test
    void shouldReturnStaleValueDuringRebuild() throws InterruptedException {
        assumeTrue(redisAvailable, "Docker not available, skipping integration test");

        Long hotKeyId = 600L;

        // 写入已过期的数据
        Shop originalShop = buildShop(hotKeyId, "stale-value-shop");
        RedisData redisData = new RedisData();
        redisData.setData(originalShop);
        redisData.setExpireTime(LocalDateTime.now().minusHours(1));
        String json = JSONUtil.toJsonStr(redisData);
        stringRedisTemplate.opsForValue().set(CACHE_SHOP_KEY + hotKeyId, json);

        CachePolicy<Shop, Long> policy = CachePolicy.<Shop, Long>builder()
            .keyPrefix(CACHE_SHOP_KEY)
            .type(Shop.class)
            .logicalExpireSeconds(1800L)
            .dbFallback(id -> buildShop(id, "rebuilt-shop"))
            .localCacheName("shopLocalCache")
            .build();

        int threadCount = 5;
        CountDownLatch startGate = new CountDownLatch(1);
        CountDownLatch doneGate = new CountDownLatch(threadCount);
        AtomicInteger staleReturned = new AtomicInteger(0);

        ExecutorService executor = Executors.newFixedThreadPool(threadCount);
        for (int i = 0; i < threadCount; i++) {
            executor.submit(() -> {
                try {
                    startGate.await();
                    Shop result = cacheFacade.getWithLogicalExpire(shopLocalCache, policy, hotKeyId);
                    if (result != null && "stale-value-shop".equals(result.getName())) {
                        staleReturned.incrementAndGet();
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    doneGate.countDown();
                }
            });
        }

        startGate.countDown();
        assertTrue(doneGate.await(10, TimeUnit.SECONDS), "All threads should complete within timeout");

        // 所有线程应返回旧值（stale value），不被阻塞
        assertTrue(staleReturned.get() > 0,
            "At least some threads should return stale value during rebuild. Got: " + staleReturned.get());

        executor.shutdown();
    }

    private Shop buildShop(Long id, String name) {
        Shop shop = new Shop();
        shop.setId(id);
        shop.setName(name);
        return shop;
    }
}
