package com.sengang.utils;

public interface MqConstants {
    // === 现有秒杀 MQ（将在 Phase 3 迁移到 RocketMQ）===
    String SECKILL_EXCHANGE_NAME = "seckill.direct";
    String SECKILL_ORDER_QUEUE_NAME = "seckill.order.queue";
    String SECKILL_ORDER_KEY = "seckill.order.save";

    // === 新增：缓存重建 RocketMQ Topic (D-02) ===
    /** 缓存重建 Topic */
    String CACHE_REBUILD_TOPIC = "cache-rebuild";
    /** 缓存重建消费者组 */
    String CACHE_REBUILD_CONSUMER_GROUP = "cache-rebuild-consumer";
    /** 缓存重建 Tag */
    String CACHE_REBUILD_TAG = "rebuild";

    // === 新增：缓存失效广播 RocketMQ Topic (D-08) ===
    /** 缓存失效 Topic (广播模式) */
    String CACHE_INVALIDATE_TOPIC = "cache-invalidate";
    /** 缓存失效消费者组（每个实例使用相同组名实现广播） */
    String CACHE_INVALIDATE_CONSUMER_GROUP = "cache-invalidate-consumer";
    /** 缓存失效 Tag */
    String CACHE_INVALIDATE_TAG = "invalidate";
    /** 缓存失效延迟 Tag (用于延迟双删) */
    String CACHE_INVALIDATE_DELAY_TAG = "invalidate-delay";
}
