package com.sengang.cache;

/**
 * 本地缓存管理器接口，支持多业务场景
 * @param <K> 缓存 key 类型
 * @param <V> 缓存 value 类型
 */
public interface LocalCacheManager<K, V> {
    /**
     * 获取缓存值
     * @param key 缓存 key
     * @return 缓存值，不存在则返回 null
     */
    V getIfPresent(K key);

    /**
     * 写入缓存
     * @param key 缓存 key
     * @param value 缓存值
     */
    void put(K key, V value);

    /**
     * 删除缓存
     * @param key 缓存 key
     */
    void evict(K key);

    /**
     * 清空所有缓存
     */
    void invalidateAll();

    /**
     * 获取缓存名称
     * @return 缓存名称
     */
    String getCacheName();
}
