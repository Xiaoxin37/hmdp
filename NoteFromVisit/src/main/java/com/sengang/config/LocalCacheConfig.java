package com.sengang.config;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.sengang.entity.Shop;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.concurrent.TimeUnit;

import static com.sengang.utils.RedisConstants.CACHE_SHOP_LOCAL_MAX_SIZE;
import static com.sengang.utils.RedisConstants.CACHE_SHOP_LOCAL_TTL;

@Configuration
public class LocalCacheConfig {

    @Bean("shopCaffeineCache")
    public Cache<Long, Shop> shopLocalCache() {
        return Caffeine.newBuilder()
                .maximumSize(CACHE_SHOP_LOCAL_MAX_SIZE)
                .expireAfterWrite(CACHE_SHOP_LOCAL_TTL, TimeUnit.MINUTES)
                .build();
    }
}
