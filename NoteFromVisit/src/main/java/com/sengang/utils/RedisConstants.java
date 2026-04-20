package com.sengang.utils;

public class RedisConstants {
    public static final String LOGIN_CODE_KEY_PREFIX = "login:code:";
    public static final Long LOGIN_CODE_TTL = 5L;
    public static final String LOGIN_USER_KEY_PREFIX = "login:token:";
    public static final Long LOGIN_USER_TTL = 3600L;

    public static final Long CACHE_NULL_TTL = 2L;

    public static final Long CACHE_SHOP_TTL = 30L;
    public static final Long CACHE_SHOP_TTL_JITTER = 10L;
    public static final String CACHE_SHOP_KEY = "cache:shop:";
    public static final Long CACHE_SHOP_LOCAL_TTL = 10L;
    public static final long CACHE_SHOP_LOCAL_MAX_SIZE = 1024L;

    public static final String LOCK_SHOP_KEY = "lock:shop:";
    public static final Long LOCK_SHOP_TTL = 10L;

    public static final String SECKILL_STOCK_KEY = "seckill:stock:";
    public static final String BLOG_LIKED_KEY = "blog:liked:";
    public static final String FEED_KEY = "feed:";
    public static final String SHOP_GEO_KEY = "shop:geo:";
    public static final String USER_SIGN_KEY = "sign:";
    public static final String FOLLOW_KEY = "follow:";

    // === 新增：缓存重建锁常量 (D-03) ===
    /** 缓存重建锁 key 前缀 */
    public static final String LOCK_CACHE_REBUILD_KEY = "lock:cache:rebuild:";
    /** 缓存重建锁等待时间（秒） */
    public static final Long LOCK_CACHE_REBUILD_WAIT_TIME = 1L;
    /** 缓存重建锁租期（秒），Redisson Watchdog 会自动续期 */
    public static final Long LOCK_CACHE_REBUILD_LEASE_TIME = -1L;

    // === 新增：延迟双删常量 (D-05) ===
    /** 延迟双删延迟时间（毫秒） */
    public static final Long DELAY_DELETE_MILLIS = 500L;
    /** 延迟双删最大重试次数 */
    public static final Integer DELAY_DELETE_MAX_RETRIES = 3;

    // === 新增：秒杀临时订单标记常量 (D-05, D-09) ===
    /**
     * 临时订单状态标记 key 前缀 (D-05)
     * 完整 key = SECKILL_PENDING_KEY_PREFIX + voucherId + ":" + userId + ":pending"
     * 示例: seckill:order:1001:12345:pending
     */
    public static final String SECKILL_PENDING_KEY_PREFIX = "seckill:order:";
    /** 临时订单标记 TTL（分钟），需覆盖 RocketMQ 回查窗口（默认 1 分钟，最多 15 次） */
    public static final Long SECKILL_PENDING_TTL_MINUTES = 5L;
    /** 一人一单 set key 前缀，完整 key = SECKILL_ORDER_KEY_PREFIX + voucherId */
    public static final String SECKILL_ORDER_KEY_PREFIX = "seckill:order:";
}
