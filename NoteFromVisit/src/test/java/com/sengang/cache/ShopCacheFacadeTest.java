package com.sengang.cache;

import com.github.benmanes.caffeine.cache.Caffeine;
import com.sengang.entity.Shop;
import com.sengang.utils.CacheUtils;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static com.sengang.utils.RedisConstants.CACHE_NULL_TTL;
import static com.sengang.utils.RedisConstants.CACHE_SHOP_KEY;
import static com.sengang.utils.RedisConstants.CACHE_SHOP_TTL;
import static com.sengang.utils.RedisConstants.CACHE_SHOP_TTL_JITTER;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ShopCacheFacadeTest {

    private CacheUtils cacheUtils;
    private ShopLocalCache shopLocalCache;
    private StringRedisTemplate stringRedisTemplate;
    private ValueOperations<String, String> valueOperations;

    @BeforeEach
    void setUp() {
        cacheUtils = new CacheUtils();
        shopLocalCache = new ShopLocalCache();
        stringRedisTemplate = mock(StringRedisTemplate.class);
        valueOperations = mock(ValueOperations.class);

        ReflectionTestUtils.setField(shopLocalCache, "localCache", Caffeine.newBuilder().build());
        ReflectionTestUtils.setField(cacheUtils, "shopLocalCache", shopLocalCache);
        ReflectionTestUtils.setField(cacheUtils, "stringRedisTemplate", stringRedisTemplate);

        when(stringRedisTemplate.opsForValue()).thenReturn(valueOperations);
    }

    @Test
    void shouldReturnShopFromLocalCacheBeforeTouchingRedis() {
        Shop shop = buildShop(1L, "local-shop");
        shopLocalCache.put(shop);

        AtomicBoolean dbCalled = new AtomicBoolean(false);
        Shop result = cacheUtils.queryShopByIdWithLayeredCache(1L, id -> {
            dbCalled.set(true);
            return null;
        });

        assertEquals("local-shop", result.getName());
        assertFalse(dbCalled.get());
        verifyNoInteractions(stringRedisTemplate);
    }

    @Test
    void shouldReadRedisAndBackfillLocalCache() {
        Shop shop = buildShop(2L, "redis-shop");
        when(valueOperations.get(CACHE_SHOP_KEY + 2L)).thenReturn("{\"id\":2,\"name\":\"redis-shop\"}");

        Shop result = cacheUtils.queryShopByIdWithLayeredCache(2L, id -> null);

        assertNotNull(result);
        assertEquals("redis-shop", result.getName());
        assertEquals("redis-shop", shopLocalCache.getIfPresent(2L).getName());
        verify(valueOperations, never()).set(eq(CACHE_SHOP_KEY + 2L), anyString(), anyLong(), any(TimeUnit.class));
    }

    @Test
    void shouldWriteRedisWithJitterAndBackfillLocalCacheAfterDbFallback() {
        Shop shop = buildShop(3L, "db-shop");

        when(valueOperations.get(CACHE_SHOP_KEY + 3L)).thenReturn(null);
        Shop result = cacheUtils.queryShopByIdWithLayeredCache(3L, id -> shop);

        ArgumentCaptor<Long> ttlCaptor = ArgumentCaptor.forClass(Long.class);
        verify(valueOperations).set(eq(CACHE_SHOP_KEY + 3L), anyString(), ttlCaptor.capture(), eq(TimeUnit.MINUTES));

        long ttl = ttlCaptor.getValue();
        assertTrue(ttl >= CACHE_SHOP_TTL);
        assertTrue(ttl < CACHE_SHOP_TTL + CACHE_SHOP_TTL_JITTER);
        assertEquals("db-shop", result.getName());
        assertEquals("db-shop", shopLocalCache.getIfPresent(3L).getName());
    }

    @Test
    void shouldCacheNullMarkerWhenDbReturnsNull() {
        when(valueOperations.get(CACHE_SHOP_KEY + 4L)).thenReturn(null);

        Shop result = cacheUtils.queryShopByIdWithLayeredCache(4L, id -> null);

        assertNull(result);
        assertNull(shopLocalCache.getIfPresent(4L));
        verify(valueOperations).set(CACHE_SHOP_KEY + 4L, "", CACHE_NULL_TTL, TimeUnit.MINUTES);
    }

    @Test
    void shouldNotWriteLogicalExpirePayloadWhenPassThroughDbReturnsNull() {
        Shop result = cacheUtils.queryWithPassThrough(
            CACHE_SHOP_KEY,
            8L,
            Shop.class,
            id -> null,
            CACHE_SHOP_TTL,
            TimeUnit.MINUTES
        );

        assertNull(result);
        verify(valueOperations).set(CACHE_SHOP_KEY + 8L, "", CACHE_NULL_TTL, TimeUnit.MINUTES);
        verify(valueOperations, never()).set(eq(CACHE_SHOP_KEY + 8L), anyString());
    }

    private Shop buildShop(Long id, String name) {
        Shop shop = new Shop();
        shop.setId(id);
        shop.setName(name);
        return shop;
    }
}
