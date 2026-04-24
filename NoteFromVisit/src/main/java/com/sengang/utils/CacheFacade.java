package com.sengang.utils;

import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.sengang.cache.LocalCacheManager;
import com.sengang.cache.message.CacheInvalidateMessage;
import com.sengang.cache.message.CacheRebuildMessage;
import lombok.extern.slf4j.Slf4j;
import org.apache.rocketmq.client.producer.SendCallback;
import org.apache.rocketmq.client.producer.SendResult;
import org.apache.rocketmq.spring.core.RocketMQTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.messaging.Message;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.stereotype.Component;

import javax.annotation.Resource;
import java.time.LocalDateTime;
import java.util.concurrent.TimeUnit;

import static com.sengang.utils.MqConstants.*;
import static com.sengang.utils.RedisConstants.*;

/**
 * 统一缓存执行器 (D-01, D-02, D-05, D-07, D-08)
 * <p>
 * 读取链路：本地缓存 -> Redis(逻辑过期) -> DB 回源
 * 更新链路：事务提交后立即删除 Redis + MQ 广播失效 + MQ 延迟双删
 */
@Component
@Slf4j
public class CacheFacade {

    @Resource
    private StringRedisTemplate stringRedisTemplate;
    @Resource
    private RocketMQTemplate rocketMQTemplate;

    /**
     * 带逻辑过期的分级缓存读取 (D-01, D-02, D-09, D-10)
     * <p>
     * 读取链路：本地缓存 -> Redis(逻辑过期) -> DB 回源
     * <ul>
     *   <li>本地缓存命中 -> 直接返回</li>
     *   <li>Redis 未命中 -> 回源 DB 并写入缓存</li>
     *   <li>Redis 命中但逻辑过期 -> 返回旧值，发送 MQ 重建消息 (D-01, D-02)</li>
     *   <li>Redis 命中且未过期 -> 写入本地缓存并返回</li>
     * </ul>
     *
     * @param localCacheManager 本地缓存管理器
     * @param policy            缓存策略配置
     * @param id                数据 ID
     * @return 缓存数据，可能为旧值（逻辑过期时）
     */
    public <T, ID> T getWithLogicalExpire(LocalCacheManager<Long, T> localCacheManager,
                                          CachePolicy<T, ID> policy, ID id) {
        // 1. 查本地缓存
        @SuppressWarnings("unchecked")
        T local = localCacheManager.getIfPresent((Long) id);
        if (local != null) {
            return local;
        }

        // 2. 查 Redis
        String key = policy.getKeyPrefix() + id;
        String json = stringRedisTemplate.opsForValue().get(key);

        // 2.1 空值缓存命中
        if (json != null && json.isEmpty()) {
            return null;
        }

        // 2.2 Redis 未命中 -> 回源 DB
        if (StrUtil.isBlank(json)) {
            T data = policy.getDbFallback().apply(id);
            if (data == null) {
                stringRedisTemplate.opsForValue().set(key, "",
                    policy.getNullCacheTtlMinutes(), TimeUnit.MINUTES);
                return null;
            }
            setWithLogicalExpire(key, data, policy.getLogicalExpireSeconds());
            localCacheManager.put((Long) id, data);
            return data;
        }

        // 3. 反序列化 RedisData
        RedisData redisData = JSONUtil.toBean(json, RedisData.class);
        T data = JSONUtil.toBean((JSONObject) redisData.getData(), policy.getType());
        LocalDateTime expireTime = redisData.getExpireTime();

        // 4. 检查逻辑过期 (D-01)
        if (expireTime != null && expireTime.isAfter(LocalDateTime.now())) {
            localCacheManager.put((Long) id, data);
            return data;
        }

        // 5. 已过期 -> 发送 RocketMQ 重建消息 (D-02)，返回旧值 (D-01)
        try {
            CacheRebuildMessage rebuildMsg = new CacheRebuildMessage(
                policy.getKeyPrefix(), (Long) id, policy.getLocalCacheName());
            Message<CacheRebuildMessage> message = MessageBuilder.withPayload(rebuildMsg).build();

            // 异步发送，不阻塞请求
            rocketMQTemplate.asyncSend(CACHE_REBUILD_TOPIC + ":" + CACHE_REBUILD_TAG, message,
                new SendCallback() {
                    @Override
                    public void onSuccess(SendResult sendResult) {
                        log.info("缓存重建消息发送成功，keyPrefix={}, id={}", policy.getKeyPrefix(), id);
                    }
                    @Override
                    public void onException(Throwable e) {
                        log.error("缓存重建消息发送失败，keyPrefix={}, id={}", policy.getKeyPrefix(), id, e);
                    }
                });
            log.info("缓存逻辑过期，已发送重建消息，keyPrefix={}, id={}", policy.getKeyPrefix(), id);
        } catch (Exception e) {
            log.error("发送缓存重建消息失败，keyPrefix={}, id={}", policy.getKeyPrefix(), id, e);
        }

        return data;
    }

    /**
     * 写入带逻辑过期的缓存数据
     *
     * @param key                  Redis key
     * @param value                缓存数据
     * @param logicalExpireSeconds 逻辑过期时间（秒）
     */
    public <T> void setWithLogicalExpire(String key, T value, Long logicalExpireSeconds) {
        RedisData redisData = new RedisData();
        redisData.setData(value);
        redisData.setExpireTime(LocalDateTime.now().plusSeconds(logicalExpireSeconds));
        stringRedisTemplate.opsForValue().set(key, JSONUtil.toJsonStr(redisData));
    }

    /**
     * 事务提交后立即失效缓存 + 发送延迟双删消息 (D-05, D-07, D-08)
     * <p>
     * 执行步骤：
     * 1. 立即删除 Redis 缓存 (D-05 第一步)
     * 2. 发送 MQ 失效广播，让其他实例删除本地缓存 (D-08)
     * 3. 发送 MQ 延迟消息实现延迟双删 (D-05 第二步)
     *
     * @param keyPrefix      Redis key 前缀
     * @param id             数据 ID
     * @param localCacheName 本地缓存名称
     */
    public void invalidateAfterCommit(String keyPrefix, Long id, String localCacheName) {
        // 立即删除 Redis 缓存 (D-05 第一步)
        stringRedisTemplate.delete(keyPrefix + id);

        // 发送 RocketMQ 失效广播，让其他实例删除本地缓存 (D-08)
        try {
            CacheInvalidateMessage invalidateMsg = new CacheInvalidateMessage(
                keyPrefix, id, localCacheName, false);
            rocketMQTemplate.convertAndSend(CACHE_INVALIDATE_TOPIC + ":" + CACHE_INVALIDATE_TAG, invalidateMsg);
        } catch (Exception e) {
            log.error("发送缓存失效广播失败，keyPrefix={}, id={}", keyPrefix, id, e);
        }

        // 发送 RocketMQ 延迟消息实现延迟双删 (D-05 第二步)
        // 使用 syncSendDelayTimeSeconds 发送 5 秒延迟消息，足够覆盖并发读写窗口
        try {
            CacheInvalidateMessage delayMsg = new CacheInvalidateMessage(
                keyPrefix, id, localCacheName, true);
            Message<CacheInvalidateMessage> message = MessageBuilder.withPayload(delayMsg).build();
            // 使用 syncSendDelayTimeSeconds 发送延迟消息，5 秒后消费
            rocketMQTemplate.syncSendDelayTimeSeconds(
                CACHE_INVALIDATE_TOPIC + ":" + CACHE_INVALIDATE_DELAY_TAG,
                message,
                5 // 5 秒延迟
            );
            log.info("延迟双删消息发送成功，keyPrefix={}, id={}", keyPrefix, id);
        } catch (Exception e) {
            log.error("发送延迟双删消息失败，keyPrefix={}, id={}", keyPrefix, id, e);
        }
    }
}
