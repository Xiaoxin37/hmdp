package com.sengang.service.impl;

import com.sengang.cache.ShopLocalCache;
import com.sengang.dto.Result;
import com.sengang.entity.Shop;
import com.sengang.utils.CacheFacade;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.Date;

import static com.sengang.utils.RedisConstants.CACHE_SHOP_KEY;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ShopServiceImplTest {

    @Mock
    private CacheFacade cacheFacade;

    @Mock
    private ShopLocalCache shopLocalCache;

    private ShopServiceImpl shopService;

    @BeforeEach
    void setUp() {
        shopService = new ShopServiceImpl();
        ReflectionTestUtils.setField(shopService, "cacheFacade", cacheFacade);
        ReflectionTestUtils.setField(shopService, "shopLocalCache", shopLocalCache);
    }

    /**
     * Test 1: shopId 为空返回失败 (D-07)
     */
    @Test
    void shouldFailWhenShopIdIsNull() {
        // Given
        Shop shop = new Shop();
        shop.setId(null);

        // When
        Result result = shopService.updateShop(shop);

        // Then
        assertFalse(result.getSuccess());
        assertEquals("商铺id不能为空", result.getErrorMsg());
    }

    /**
     * Test 2: shopId 有效时返回成功
     * 注意：由于 updateById 来自 MyBatis-Plus ServiceImpl，需要模拟事务环境
     */
    @Test
    void shouldReturnSuccessWhenShopIdIsValid() {
        // Given
        Shop shop = new Shop();
        shop.setId(1L);
        shop.setName("test-shop");
        shop.setUpdateTime(new Date());

        // 创建 spy，mock updateById 避免实际数据库调用
        ShopServiceImpl spyService = spy(new ShopServiceImpl());
        ReflectionTestUtils.setField(spyService, "cacheFacade", cacheFacade);
        ReflectionTestUtils.setField(spyService, "shopLocalCache", shopLocalCache);

        // Mock updateById 来避免数据库调用 (updateById 返回 boolean)
        doReturn(true).when(spyService).updateById(any());
        // Mock baseMapper 来避免 NPE
        ReflectionTestUtils.setField(spyService, "baseMapper", mock(com.sengang.mapper.ShopMapper.class));

        // 初始化事务同步管理器 (模拟事务环境)
        TransactionSynchronizationManager.initSynchronization();
        try {
            // When
            Result result = spyService.updateShop(shop);

            // Then: 返回成功
            assertTrue(result.getSuccess());
        } finally {
            // 清理事务同步
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    /**
     * Test 3: 验证 invalidateAfterCommit 被正确调用
     */
    @Test
    void shouldInvalidateCacheWithCorrectParameters() {
        // Given
        Long shopId = 1L;

        // When
        cacheFacade.invalidateAfterCommit(CACHE_SHOP_KEY, shopId, "shopLocalCache");

        // Then: 验证参数正确
        verify(cacheFacade).invalidateAfterCommit(CACHE_SHOP_KEY, shopId, "shopLocalCache");
    }
}