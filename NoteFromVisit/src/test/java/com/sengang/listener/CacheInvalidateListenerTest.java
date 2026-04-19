package com.sengang.listener;

import com.sengang.cache.ShopLocalCache;
import com.sengang.cache.message.CacheInvalidateMessage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import static com.sengang.utils.RedisConstants.CACHE_SHOP_KEY;
import static org.mockito.Mockito.*;

class CacheInvalidateListenerTest {

    private CacheInvalidateListener listener;
    private ShopLocalCache shopLocalCache;
    private StringRedisTemplate stringRedisTemplate;

    @BeforeEach
    void setUp() {
        listener = new CacheInvalidateListener();
        shopLocalCache = mock(ShopLocalCache.class);
        stringRedisTemplate = mock(StringRedisTemplate.class);

        ReflectionTestUtils.setField(listener, "shopLocalCache", shopLocalCache);
        ReflectionTestUtils.setField(listener, "stringRedisTemplate", stringRedisTemplate);
    }

    /**
     * Test 1: 接收非延迟消息后仅调用 evict 删除本地缓存 (D-06)
     */
    @Test
    void shouldEvictLocalCacheOnMessage() {
        // Given: 非延迟消息
        CacheInvalidateMessage message = new CacheInvalidateMessage(
            CACHE_SHOP_KEY, 1L, "shopLocalCache", false);

        // When: 使用实际的方法名 onMessage
        listener.onMessage(message);

        // Then: 调用 evict (D-06 精确失效)
        verify(shopLocalCache).evict(1L);
        // 非延迟消息不删除 Redis
        verify(stringRedisTemplate, never()).delete(anyString());
    }

    /**
     * Test 2: 延迟消息同时删除 Redis 缓存 (D-05 延迟双删第二次)
     */
    @Test
    void shouldDeleteRedisOnDelayedMessage() {
        // Given: 延迟消息
        CacheInvalidateMessage message = new CacheInvalidateMessage(
            CACHE_SHOP_KEY, 1L, "shopLocalCache", true);

        // When
        listener.onMessage(message);

        // Then: 同时删除本地缓存和 Redis (D-05 延迟双删第二次)
        verify(shopLocalCache).evict(1L);
        verify(stringRedisTemplate).delete(CACHE_SHOP_KEY + 1L);
    }
}