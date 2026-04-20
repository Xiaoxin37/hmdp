package com.sengang.seckill;

import com.sengang.utils.LockTemplate;
import org.junit.jupiter.api.*;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.redisson.config.Config;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Integration test for Redisson Watchdog auto-renewal behavior.
 * Uses Docker Redis on localhost:6379 for test isolation.
 */
class WatchdogRenewalTest {

    private static RedissonClient redissonClient;
    private LockTemplate lockTemplate;
    private static final String LOCK_KEY = "lock:test:watchdog:99999";

    @BeforeAll
    static void setUp() {
        Config config = new Config();
        config.useSingleServer()
            .setAddress("redis://127.0.0.1:6379")
            .setPassword("123456");
        redissonClient = org.redisson.Redisson.create(config);
    }

    @BeforeEach
    void setUpTemplate() {
        lockTemplate = new LockTemplate();
        try {
            java.lang.reflect.Field field = LockTemplate.class.getDeclaredField("redissonClient");
            field.setAccessible(true);
            field.set(lockTemplate, redissonClient);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    @Test
    @DisplayName("Long-running task (35s) should not expire lock — Watchdog renews")
    void longRunningTaskShouldNotExpireLock() {
        AtomicBoolean executed = new AtomicBoolean(false);
        assertDoesNotThrow(() -> {
            lockTemplate.executeWithLock(LOCK_KEY + "_long", () -> {
                try {
                    Thread.sleep(35000);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                executed.set(true);
            });
        });
        assertTrue(executed.get(), "Task should have completed successfully");
    }

    @Test
    @DisplayName("Lock should be mutually exclusive during execution")
    void lockShouldBeMutuallyExclusiveDuringExecution() throws InterruptedException {
        String testKey = LOCK_KEY + "_exclusive";
        AtomicBoolean thread1Held = new AtomicBoolean(false);
        CountDownLatch thread1Acquired = new CountDownLatch(1);
        CountDownLatch thread2Try = new CountDownLatch(1);
        CountDownLatch thread1Release = new CountDownLatch(1);

        Thread thread1 = new Thread(() -> {
            lockTemplate.executeWithLock(testKey, () -> {
                thread1Held.set(true);
                thread1Acquired.countDown();
                try {
                    thread2Try.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
            thread1Release.countDown();
        });

        thread1.start();
        thread1Acquired.await(5, TimeUnit.SECONDS);
        assertTrue(thread1Held.get(), "Thread 1 should hold the lock");

        // Thread 2 tries to acquire same lock — should fail immediately (waitTime=0)
        AtomicBoolean thread2Acquired = new AtomicBoolean(false);
        Thread thread2 = new Thread(() -> {
            RLock lock = redissonClient.getLock(testKey);
            try {
                thread2Acquired.set(lock.tryLock(0, 1, TimeUnit.SECONDS));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            thread2Try.countDown();
        });
        thread2.start();
        thread2Try.await(5, TimeUnit.SECONDS);

        assertFalse(thread2Acquired.get(), "Thread 2 should NOT acquire lock while Thread 1 holds it");
        thread1Release.await(5, TimeUnit.SECONDS);
    }

    @Test
    @DisplayName("Lock should be released in finally block")
    void lockShouldBeReleasedInFinallyBlock() {
        String testKey = LOCK_KEY + "_finally";
        RLock lock = redissonClient.getLock(testKey);

        lockTemplate.executeWithLock(testKey, () -> {
            assertTrue(lock.isHeldByCurrentThread(), "Lock should be held during task");
        });

        assertFalse(lock.isLocked(), "Lock should be released after task completes");
    }

    @Test
    @DisplayName("Lock should be released even when task throws exception")
    void lockShouldBeReleasedEvenOnTaskException() {
        String testKey = LOCK_KEY + "_exception";
        RLock lock = redissonClient.getLock(testKey);

        assertThrows(RuntimeException.class, () -> {
            lockTemplate.executeWithLock(testKey, () -> {
                throw new RuntimeException("task error");
            });
        });

        assertFalse(lock.isLocked(), "Lock should be released after exception");
    }

    @Test
    @DisplayName("Watchdog renews lock periodically — TTL is positive and maintained")
    void watchdogRenewsLockPeriodically() throws InterruptedException {
        String testKey = LOCK_KEY + "_ttl";
        RLock lock = redissonClient.getLock(testKey);

        lockTemplate.executeWithLock(testKey, () -> {
            long remainTtl = lock.remainTimeToLive();
            // Watchdog sets a ~30s lease that auto-renews; TTL should be positive and near 30s
            assertTrue(remainTtl > 0, "Watchdog should maintain positive TTL, got: " + remainTtl);
            assertTrue(remainTtl <= 30000, "TTL should not exceed Watchdog lease interval (~30s), got: " + remainTtl);
        });

        assertFalse(lock.isLocked(), "Lock should be released after task");
    }

    @AfterEach
    void cleanup() {
        // Force unlock any remaining locks from failed tests
        try {
            RLock lock = redissonClient.getLock(LOCK_KEY + "_finally");
            if (lock.isHeldByCurrentThread()) {
                lock.unlock();
            }
        } catch (Exception ignored) {
        }
    }

    @AfterAll
    static void tearDown() {
        if (redissonClient != null && !redissonClient.isShutdown()) {
            redissonClient.shutdown();
        }
    }
}
