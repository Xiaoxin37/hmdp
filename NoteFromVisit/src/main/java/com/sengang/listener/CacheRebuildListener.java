package com.sengang.listener;

import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.sengang.cache.message.CacheRebuildMessage;
import com.sengang.entity.Shop;
import com.sengang.service.ShopService;
import com.sengang.utils.CacheFacade;
import com.sengang.utils.RedisData;
import lombok.extern.slf4j.Slf4j;
import org.apache.rocketmq.spring.annotation.RocketMQMessageListener;
import org.apache.rocketmq.spring.core.RocketMQListener;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import javax.annotation.Resource;
import java.time.LocalDateTime;
import java.util.concurrent.TimeUnit;

import static com.sengang.utils.MqConstants.*;
import static com.sengang.utils.RedisConstants.*;

/**
 * 缓存重建 RocketMQ 消费者 (D-02, D-03, D-04)
 * <p>
 * 使用 Redisson 锁 + Watchdog 保证重建互斥 (D-03)
 * 重建失败时记录日志并继续返回旧值 (D-04)
 */
@Component
@Slf4j
@RocketMQMessageListener(
    topic = CACHE_REBUILD_TOPIC,
    consumerGroup = CACHE_REBUILD_CONSUMER_GROUP,
    selectorExpression = CACHE_REBUILD_TAG
)
public class CacheRebuildListener implements RocketMQListener<CacheRebuildMessage> {

    @Resource
    private RedissonClient redissonClient;
    @Resource
    private StringRedisTemplate stringRedisTemplate;
    @Resource
    private CacheFacade cacheFacade;
    @Resource
    private ShopService shopService;

    @Override
    public void onMessage(CacheRebuildMessage message) {
        String keyPrefix = message.getKeyPrefix();
        Long id = message.getId();
        String lockKey = LOCK_CACHE_REBUILD_KEY + keyPrefix + id;

        RLock lock = redissonClient.getLock(lockKey);
        try {
            // 尝试获取 Redisson 锁，leaseTime=-1 启用 Watchdog 自动续期 (D-03)
            boolean acquired = lock.tryLock(
                LOCK_CACHE_REBUILD_WAIT_TIME,
                LOCK_CACHE_REBUILD_LEASE_TIME,
                TimeUnit.SECONDS
            );

            if (!acquired) {
                log.info("缓存重建锁获取失败，可能其他实例正在重建，keyPrefix={}, id={}", keyPrefix, id);
                return;
            }

            // Double-check：获取锁后再次检查缓存是否已重建
            String key = keyPrefix + id;
            String json = stringRedisTemplate.opsForValue().get(key);
            if (json != null && !json.isEmpty()) {
                RedisData redisData = JSONUtil.toBean(json, RedisData.class);
                if (redisData.getExpireTime() != null &&
                    redisData.getExpireTime().isAfter(LocalDateTime.now())) {
                    log.info("缓存已被其他实例重建，跳过，keyPrefix={}, id={}", keyPrefix, id);
                    return;
                }
            }

            // 执行重建：从 DB 回源并写入 Redis
            log.info("开始缓存重建，keyPrefix={}, id={}", keyPrefix, id);
            doRebuild(keyPrefix, id);

        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.error("缓存重建被中断，keyPrefix={}, id={}", keyPrefix, id, e);
        } catch (Exception e) {
            // 重建失败时记录日志并继续返回旧值 (D-04)
            log.error("缓存重建失败，keyPrefix={}, id={}，等待下次触发", keyPrefix, id, e);
        } finally {
            if (lock.isHeldByCurrentThread()) {
                lock.unlock();
            }
        }
    }

    /**
     * 执行重建
     */
    private void doRebuild(String keyPrefix, Long id) {
        if (CACHE_SHOP_KEY.equals(keyPrefix)) {
            rebuildShop(id);
        } else {
            log.warn("未知的缓存 key 前缀，无法重建，keyPrefix={}", keyPrefix);
        }
    }

    private void rebuildShop(Long id) {
        Shop shop = shopService.getById(id);
        String key = CACHE_SHOP_KEY + id;
        if (shop == null) {
            stringRedisTemplate.opsForValue().set(key, "", CACHE_NULL_TTL, TimeUnit.MINUTES);
            return;
        }
        cacheFacade.setWithLogicalExpire(key, shop, CACHE_SHOP_TTL * 60L);
        log.info("商户缓存重建完成，id={}", id);
    }
}