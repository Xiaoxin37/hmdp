package com.sengang.cache;

import com.github.benmanes.caffeine.cache.Cache;
import com.sengang.entity.Shop;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

import javax.annotation.Resource;

@Component
public class ShopLocalCache implements LocalCacheManager<Long, Shop> {

    @Resource
    @Qualifier("shopCaffeineCache")
    private Cache<Long, Shop> localCache;

    @Override
    public Shop getIfPresent(Long id) {
        if (id == null) {
            return null;
        }
        return localCache.getIfPresent(id);
    }

    @Override
    public void put(Long id, Shop shop) {
        if (id == null || shop == null) {
            return;
        }
        localCache.put(id, shop);
    }

    /**
     * 保留原有 put(Shop) 方法以兼容现有代码
     * @deprecated 使用 {@link #put(Object, Object)} 代替
     */
    @Deprecated
    public void put(Shop shop) {
        if (shop == null || shop.getId() == null) {
            return;
        }
        put(shop.getId(), shop);
    }

    @Override
    public void evict(Long id) {
        if (id == null) {
            return;
        }
        localCache.invalidate(id);
    }

    @Override
    public void invalidateAll() {
        localCache.invalidateAll();
    }

    @Override
    public String getCacheName() {
        return "shopLocalCache";
    }
}
