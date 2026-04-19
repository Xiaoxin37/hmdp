package com.sengang.listener;

import com.sengang.cache.ShopLocalCache;
import com.sengang.cache.message.CacheInvalidateMessage;
import lombok.extern.slf4j.Slf4j;
import org.apache.rocketmq.spring.annotation.MessageModel;
import org.apache.rocketmq.spring.annotation.RocketMQMessageListener;
import org.apache.rocketmq.spring.core.RocketMQListener;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import javax.annotation.Resource;

import static com.sengang.utils.MqConstants.*;

/**
 * 缓存失效广播 RocketMQ 消费者 (D-06, D-08)
 * <p>
 * 使用广播模式，每个实例都会收到消息
 * 接收失效消息后：
 * 1. 删除本地缓存 (按 shopId 精确失效 D-06)
 * 2. 如果是延迟消息，同时删除 Redis 缓存
 */
@Component
@Slf4j
@RocketMQMessageListener(
    topic = CACHE_INVALIDATE_TOPIC,
    consumerGroup = CACHE_INVALIDATE_CONSUMER_GROUP,
    selectorExpression = CACHE_INVALIDATE_TAG + " || " + CACHE_INVALIDATE_DELAY_TAG,
    messageModel = MessageModel.BROADCASTING
)
public class CacheInvalidateListener implements RocketMQListener<CacheInvalidateMessage> {

    @Resource
    private ShopLocalCache shopLocalCache;
    @Resource
    private StringRedisTemplate stringRedisTemplate;

    @Override
    public void onMessage(CacheInvalidateMessage message) {
        String keyPrefix = message.getKeyPrefix();
        Long id = message.getId();
        boolean delayed = message.isDelayed();

        // 按精确 ID 失效本地缓存 (D-06)
        shopLocalCache.evict(id);
        log.info("本地缓存失效，keyPrefix={}, id={}, delayed={}", keyPrefix, id, delayed);

        // 延迟双删第二次：删除 Redis 缓存 (D-05)
        if (delayed) {
            stringRedisTemplate.delete(keyPrefix + id);
            log.info("延迟双删第二次删除 Redis 缓存，keyPrefix={}, id={}", keyPrefix, id);
        }
    }
}