package com.sengang.utils;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;

import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * Unit tests for LockTemplate — verifies lock acquisition, Watchdog mode,
 * exception safety, and reentrant support.
 */
@ExtendWith(MockitoExtension.class)
class LockTemplateTest {

    @Mock
    private RedissonClient redissonClient;

    @Mock
    private RLock rLock;

    @InjectMocks
    private LockTemplate lockTemplate;

    @BeforeEach
    void setUp() {
        lenient().when(redissonClient.getLock(anyString())).thenReturn(rLock);
    }

    @Test
    void executeWithLockRunnable_shouldAcquireExecuteAndRelease() throws InterruptedException {
        when(rLock.tryLock(0, -1, TimeUnit.SECONDS)).thenReturn(true);
        when(rLock.isHeldByCurrentThread()).thenReturn(true);

        final boolean[] executed = {false};
        lockTemplate.executeWithLock("test:lock", () -> executed[0] = true);

        assertTrue(executed[0]);
        verify(rLock).tryLock(0, -1, TimeUnit.SECONDS);
        verify(rLock).unlock();
    }

    @Test
    void executeWithLockSupplier_shouldAcquireExecuteReturnAndRelease() throws InterruptedException {
        when(rLock.tryLock(0, -1, TimeUnit.SECONDS)).thenReturn(true);
        when(rLock.isHeldByCurrentThread()).thenReturn(true);

        String result = lockTemplate.executeWithLock("test:lock", () -> "hello");

        assertEquals("hello", result);
        verify(rLock).tryLock(0, -1, TimeUnit.SECONDS);
        verify(rLock).unlock();
    }

    @Test
    void executeWithLock_shouldUseWatchdogParameters() throws InterruptedException {
        when(rLock.tryLock(0, -1, TimeUnit.SECONDS)).thenReturn(true);
        when(rLock.isHeldByCurrentThread()).thenReturn(true);

        lockTemplate.executeWithLock("test:lock", () -> {});

        verify(rLock).tryLock(eq(0L), eq(-1L), eq(TimeUnit.SECONDS));
    }

    @Test
    void executeWithLock_shouldThrowWhenLockAcquisitionFails() throws InterruptedException {
        when(rLock.tryLock(0, -1, TimeUnit.SECONDS)).thenReturn(false);

        RuntimeException ex = assertThrows(RuntimeException.class,
            () -> lockTemplate.executeWithLock("test:lock", () -> {}));

        assertTrue(ex.getMessage().contains("Failed to acquire lock"));
        verify(rLock, never()).unlock();
    }

    @Test
    void executeWithLock_shouldUnlockInFinallyWhenTaskThrows() throws InterruptedException {
        when(rLock.tryLock(0, -1, TimeUnit.SECONDS)).thenReturn(true);
        when(rLock.isHeldByCurrentThread()).thenReturn(true);

        assertThrows(IllegalStateException.class,
            () -> lockTemplate.executeWithLock("test:lock", () -> {
                throw new IllegalStateException("task error");
            }));

        verify(rLock).unlock();
    }

    @Test
    void executeWithLock_shouldSupportReentrantCalls() throws InterruptedException {
        when(rLock.tryLock(0, -1, TimeUnit.SECONDS)).thenReturn(true);
        when(rLock.isHeldByCurrentThread()).thenReturn(true, true);

        final int[] count = {0};
        lockTemplate.executeWithLock("test:lock", () -> {
            count[0]++;
            lockTemplate.executeWithLock("test:lock", () -> count[0]++);
        });

        assertEquals(2, count[0]);
        verify(rLock, times(2)).tryLock(0, -1, TimeUnit.SECONDS);
        verify(rLock, times(2)).unlock();
    }
}
