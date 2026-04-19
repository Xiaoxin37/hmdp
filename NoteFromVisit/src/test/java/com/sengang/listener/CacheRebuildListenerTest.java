package com.sengang.listener;

import cn.hutool.json.JSONUtil;
import com.sengang.cache.ShopLocalCache;
import com.sengang.cache.message.CacheRebuildMessage;
import com.sengang.entity.Shop;
import com.sengang.service.ShopService;
import com.sengang.utils.CacheFacade;
import com.sengang.utils.RedisData;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.concurrent.TimeUnit;

import static com.sengang.utils.RedisConstants.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class CacheRebuildListenerTest {

    private CacheRebuildListener listener;
    private RedissonClient redissonClient;
    private RLock lock;
    private StringRedisTemplate stringRedisTemplate;
    private ValueOperations<String, String> valueOperations;
    private ShopService shopService;
    private CacheFacade cacheFacade;

    @BeforeEach
    void setUp() {
        listener = new CacheRebuildListener();
        redissonClient = mock(RedissonClient.class);
        lock = mock(RLock.class);
        stringRedisTemplate = mock(StringRedisTemplate.class);
        valueOperations = mock(ValueOperations.class);
        shopService = mock(ShopService.class);
        cacheFacade = mock(CacheFacade.class);

        ReflectionTestUtils.setField(listener, "redissonClient", redissonClient);
        ReflectionTestUtils.setField(listener, "stringRedisTemplate", stringRedisTemplate);
        ReflectionTestUtils.setField(listener, "shopService", shopService);
        ReflectionTestUtils.setField(listener, "cacheFacade", cacheFacade);

        when(redissonClient.getLock(anyString())).thenReturn(lock);
        when(stringRedisTemplate.opsForValue()).thenReturn(valueOperations);
    }

    /**
     * Test 1: 获取锁后执行重建 (D-03)
     */
    @Test
    void shouldRebuildWhenLockAcquired() throws Exception {
        // Given: 锁获取成功，使用 3 参数形式的 tryLock
        when(lock.tryLock(anyLong(), anyLong(), any(TimeUnit.class)))
            .thenReturn(true);
        when(lock.isHeldByCurrentThread()).thenReturn(true);
        when(valueOperations.get(CACHE_SHOP_KEY + 1L)).thenReturn(null);
        when(shopService.getById(1L)).thenReturn(buildShop(1L, "rebuild-shop"));

        CacheRebuildMessage message = new CacheRebuildMessage(CACHE_SHOP_KEY, 1L, "shopLocalCache");

        // When: 使用实际的方法名 onMessage
        listener.onMessage(message);

        // Then: 执行重建
        verify(shopService).getById(1L);
        verify(cacheFacade).setWithLogicalExpire(eq(CACHE_SHOP_KEY + 1L), any(Shop.class), anyLong());
        verify(lock).unlock();
    }

    /**
     * Test 2: 未获取锁时跳过重建 (D-03)
     */
    @Test
    void shouldSkipWhenLockNotAcquired() throws Exception {
        // Given: 锁获取失败
        when(lock.tryLock(anyLong(), anyLong(), any(TimeUnit.class)))
            .thenReturn(false);

        CacheRebuildMessage message = new CacheRebuildMessage(CACHE_SHOP_KEY, 1L, "shopLocalCache");

        // When
        listener.onMessage(message);

        // Then: 跳过重建
        verify(shopService, never()).getById(anyLong());
        verify(lock, never()).unlock();
    }

    /**
     * Test 3: 重建失败记录日志不抛异常 (D-04)
     */
    @Test
    void shouldLogAndContinueWhenRebuildFails() throws Exception {
        // Given: 锁获取成功，但重建抛异常
        when(lock.tryLock(anyLong(), anyLong(), any(TimeUnit.class)))
            .thenReturn(true);
        when(valueOperations.get(CACHE_SHOP_KEY + 1L)).thenReturn(null);
        when(shopService.getById(1L)).thenThrow(new RuntimeException("DB error"));
        when(lock.isHeldByCurrentThread()).thenReturn(true);

        CacheRebuildMessage message = new CacheRebuildMessage(CACHE_SHOP_KEY, 1L, "shopLocalCache");

        // When & Then: 不抛异常
        assertDoesNotThrow(() -> listener.onMessage(message));
        verify(lock).unlock();
    }

    private Shop buildShop(Long id, String name) {
        Shop shop = new Shop();
        shop.setId(id);
        shop.setName(name);
        return shop;
    }
}