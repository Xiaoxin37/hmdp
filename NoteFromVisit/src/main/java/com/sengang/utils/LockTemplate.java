package com.sengang.utils;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.stereotype.Component;

import javax.annotation.Resource;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * Unified Redisson lock acquisition and release template.
 * All code should use LockTemplate instead of directly calling redissonClient.getLock()
 * to ensure consistent lock behavior with Watchdog auto-renewal.
 */
@Component
public class LockTemplate {

    private static final Logger log = LoggerFactory.getLogger(LockTemplate.class);

    @Resource
    private RedissonClient redissonClient;

    /**
     * Execute a Runnable task under a distributed lock.
     *
     * @param lockKey the lock key
     * @param task    the task to execute
     */
    public void executeWithLock(String lockKey, Runnable task) {
        RLock lock = redissonClient.getLock(lockKey);
        log.info("尝试获取锁: lockKey={}", lockKey);
        try {
            boolean acquired = lock.tryLock(0, -1, TimeUnit.SECONDS);
            if (!acquired) {
                log.warn("获取锁失败: lockKey={}", lockKey);
                throw new RuntimeException("Failed to acquire lock: " + lockKey);
            }
            log.info("获取锁成功: lockKey={}", lockKey);
            task.run();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.warn("获取锁被中断: lockKey={}", lockKey, e);
            throw new RuntimeException("Lock acquisition interrupted: " + lockKey, e);
        } finally {
            if (lock.isHeldByCurrentThread()) {
                lock.unlock();
                log.debug("释放锁: lockKey={}", lockKey);
            }
        }
    }

    /**
     * Execute a Supplier task under a distributed lock and return the result.
     *
     * @param lockKey the lock key
     * @param task    the task to execute
     * @param <T>     the return type
     * @return the task result
     */
    public <T> T executeWithLock(String lockKey, Supplier<T> task) {
        RLock lock = redissonClient.getLock(lockKey);
        log.info("尝试获取锁: lockKey={}", lockKey);
        try {
            boolean acquired = lock.tryLock(0, -1, TimeUnit.SECONDS);
            if (!acquired) {
                log.warn("获取锁失败: lockKey={}", lockKey);
                throw new RuntimeException("Failed to acquire lock: " + lockKey);
            }
            log.info("获取锁成功: lockKey={}", lockKey);
            return task.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.warn("获取锁被中断: lockKey={}", lockKey, e);
            throw new RuntimeException("Lock acquisition interrupted: " + lockKey, e);
        } finally {
            if (lock.isHeldByCurrentThread()) {
                lock.unlock();
                log.debug("释放锁: lockKey={}", lockKey);
            }
        }
    }
}
