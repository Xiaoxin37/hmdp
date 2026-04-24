package com.sengang.cache;

import cn.hutool.json.JSONUtil;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.sengang.entity.Shop;
import com.sengang.utils.CacheFacade;
import com.sengang.utils.CachePolicy;
import com.sengang.utils.RedisData;
import org.apache.rocketmq.client.producer.SendCallback;
import org.apache.rocketmq.spring.core.RocketMQTemplate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.messaging.Message;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;

import static com.sengang.utils.MqConstants.CACHE_REBUILD_TAG;
import static com.sengang.utils.MqConstants.CACHE_REBUILD_TOPIC;
import static com.sengang.utils.RedisConstants.CACHE_SHOP_KEY;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class CacheFacadeTest {

    private CacheFacade cacheFacade;
    private ShopLocalCache shopLocalCache;
    private StringRedisTemplate stringRedisTemplate;
    private ValueOperations<String, String> valueOperations;
    private RocketMQTemplate rocketMQTemplate;

    @BeforeEach
    void setUp() {
        cacheFacade = new CacheFacade();
        shopLocalCache = new ShopLocalCache();
        stringRedisTemplate = mock(StringRedisTemplate.class);
        valueOperations = mock(ValueOperations.class);
        rocketMQTemplate = mock(RocketMQTemplate.class);

        // 初始化本地缓存的 Caffeine Cache
        com.github.benmanes.caffeine.cache.Cache<Long, Shop> caffeineCache = Caffeine.newBuilder().build();
        ReflectionTestUtils.setField(shopLocalCache, "localCache", caffeineCache);
        ReflectionTestUtils.setField(cacheFacade, "stringRedisTemplate", stringRedisTemplate);
        ReflectionTestUtils.setField(cacheFacade, "rocketMQTemplate", rocketMQTemplate);

        when(stringRedisTemplate.opsForValue()).thenReturn(valueOperations);
    }

    /**
     * Test 1: Redis 数据未过期时返回数据，不发送 MQ 消息
     */
    @Test
    void shouldReturnDataWhenRedisNotExpired() {
        // Given: Redis 数据未过期
        Shop shop = buildShop(1L, "test-shop");
        RedisData redisData = new RedisData();
        redisData.setData(shop);
        redisData.setExpireTime(LocalDateTime.now().plusHours(1));
        String json = JSONUtil.toJsonStr(redisData);
        when(valueOperations.get(CACHE_SHOP_KEY + 1L)).thenReturn(json);

        CachePolicy<Shop, Long> policy = buildPolicy();

        // When
        Shop result = cacheFacade.getWithLogicalExpire(shopLocalCache, policy, 1L);

        // Then: 返回数据，不发送 MQ
        assertNotNull(result);
        assertEquals("test-shop", result.getName());
        verify(rocketMQTemplate, never()).asyncSend(anyString(), any(Message.class), any(SendCallback.class));
        // 验证本地缓存回填
        assertNotNull(shopLocalCache.getIfPresent(1L));
    }

    /**
     * Test 2: Redis 数据已过期时返回旧值，发送 MQ 重建消息 (D-01, D-02)
     */
    @Test
    void shouldReturnStaleAndSendMqWhenRedisExpired() {
        // Given: Redis 数据已过期
        Shop shop = buildShop(2L, "stale-shop");
        RedisData redisData = new RedisData();
        redisData.setData(shop);
        redisData.setExpireTime(LocalDateTime.now().minusHours(1));
        String json = JSONUtil.toJsonStr(redisData);
        when(valueOperations.get(CACHE_SHOP_KEY + 2L)).thenReturn(json);

        CachePolicy<Shop, Long> policy = buildPolicy();

        // When
        Shop result = cacheFacade.getWithLogicalExpire(shopLocalCache, policy, 2L);

        // Then: 返回旧值 (D-01)，发送 MQ 重建消息 (D-02)
        assertNotNull(result);
        assertEquals("stale-shop", result.getName());
        verify(rocketMQTemplate).asyncSend(
            eq(CACHE_REBUILD_TOPIC + ":" + CACHE_REBUILD_TAG),
            any(Message.class),
            any(SendCallback.class));
    }

    /**
     * Test 3: Redis 无数据时回源 DB 并写入缓存
     */
    @Test
    void shouldFallbackToDbWhenRedisMiss() {
        // Given: Redis 未命中
        when(valueOperations.get(CACHE_SHOP_KEY + 3L)).thenReturn(null);
        Shop dbShop = buildShop(3L, "db-shop");

        CachePolicy<Shop, Long> policy = CachePolicy.<Shop, Long>builder()
            .keyPrefix(CACHE_SHOP_KEY)
            .type(Shop.class)
            .logicalExpireSeconds(1800L)
            .dbFallback(id -> dbShop)
            .localCacheName("shopLocalCache")
            .build();

        // When
        Shop result = cacheFacade.getWithLogicalExpire(shopLocalCache, policy, 3L);

        // Then: 回源 DB 并写入 Redis
        assertNotNull(result);
        assertEquals("db-shop", result.getName());
        verify(valueOperations).set(eq(CACHE_SHOP_KEY + 3L), anyString());
        // 验证本地缓存回填
        assertNotNull(shopLocalCache.getIfPresent(3L));
    }

    /**
     * Test 4: 空值缓存命中返回 null
     */
    @Test
    void shouldReturnNullWhenNullCacheHit() {
        // Given: 空值缓存命中
        when(valueOperations.get(CACHE_SHOP_KEY + 4L)).thenReturn("");

        CachePolicy<Shop, Long> policy = CachePolicy.<Shop, Long>builder()
            .keyPrefix(CACHE_SHOP_KEY)
            .type(Shop.class)
            .logicalExpireSeconds(1800L)
            .dbFallback(id -> {
                fail("空值缓存命中时不应回源 DB");
                return null;
            })
            .localCacheName("shopLocalCache")
            .build();

        // When
        Shop result = cacheFacade.getWithLogicalExpire(shopLocalCache, policy, 4L);

        // Then: 返回 null
        assertNull(result);
        verify(rocketMQTemplate, never()).asyncSend(anyString(), any(Message.class), any(SendCallback.class));
        verify(valueOperations, never()).set(eq(CACHE_SHOP_KEY + 4L), anyString(), anyLong(), any());
    }

    /**
     * Test 5: 本地缓存命中直接返回，不查 Redis
     */
    @Test
    void shouldReturnFromLocalCacheWithoutRedis() {
        // Given: 本地缓存命中
        Shop localShop = buildShop(5L, "local-shop");
        shopLocalCache.put(5L, localShop);

        CachePolicy<Shop, Long> policy = buildPolicy();

        // When
        Shop result = cacheFacade.getWithLogicalExpire(shopLocalCache, policy, 5L);

        // Then: 直接返回，不查 Redis
        assertNotNull(result);
        assertEquals("local-shop", result.getName());
        verify(stringRedisTemplate, never()).opsForValue();
    }

    /**
     * Test 6: MQ 发送失败不影响读取返回旧值 (D-04)
     */
    @Test
    void shouldStillReturnStaleWhenMqSendFails() {
        // Given: Redis 数据已过期，MQ 发送失败
        Shop shop = buildShop(6L, "stale-shop-6");
        RedisData redisData = new RedisData();
        redisData.setData(shop);
        redisData.setExpireTime(LocalDateTime.now().minusHours(1));
        String json = JSONUtil.toJsonStr(redisData);
        when(valueOperations.get(CACHE_SHOP_KEY + 6L)).thenReturn(json);
        doThrow(new RuntimeException("MQ failed")).when(rocketMQTemplate)
            .asyncSend(anyString(), any(Message.class), any(SendCallback.class));

        CachePolicy<Shop, Long> policy = buildPolicy();

        // When
        Shop result = cacheFacade.getWithLogicalExpire(shopLocalCache, policy, 6L);

        // Then: 仍返回旧值 (D-04)，MQ 发送失败不影响
        assertNotNull(result);
        assertEquals("stale-shop-6", result.getName());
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
