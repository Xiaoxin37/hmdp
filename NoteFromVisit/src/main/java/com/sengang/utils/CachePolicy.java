package com.sengang.utils;

import lombok.Builder;
import lombok.Data;

import java.util.function.Function;

/**
 * 通用缓存策略配置类
 * @param <T> 缓存数据类型
 * @param <ID> 数据 ID 类型
 */
@Data
@Builder
public class CachePolicy<T, ID> {
    /** Redis key 前缀，如 "cache:shop:" */
    private String keyPrefix;

    /** 数据类型 Class 对象，用于 JSON 反序列化 */
    private Class<T> type;

    /** 逻辑过期时间（秒） */
    private Long logicalExpireSeconds;

    /** 数据库回源函数 */
    private Function<ID, T> dbFallback;

    /** ID 提取器，用于本地缓存 key 映射 */
    private Function<T, Long> idExtractor;

    /** 本地缓存名称，用于区分不同业务的本地缓存 */
    private String localCacheName;

    /** Redis 锁 key 前缀，如 "lock:shop:" */
    private String lockKeyPrefix;

    /** 空值缓存 TTL（分钟），默认 2 */
    @Builder.Default
    private Long nullCacheTtlMinutes = 2L;

    /** Redis TTL 基准值（分钟），默认 30 */
    @Builder.Default
    private Long redisTtlMinutes = 30L;

    /** Redis TTL 抖动范围（分钟），默认 10 */
    @Builder.Default
    private Long redisTtlJitterMinutes = 10L;
}
