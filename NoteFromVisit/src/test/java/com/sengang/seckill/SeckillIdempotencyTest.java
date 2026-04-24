package com.sengang.seckill;

import com.sengang.entity.VoucherOrder;
import com.sengang.entity.SeckillVoucher;
import com.sengang.exception.DuplicateSeckillOrderException;
import com.sengang.service.SeckillVoucherService;
import com.sengang.service.impl.VoucherOrderServiceImpl;
import org.apache.rocketmq.client.producer.TransactionMQProducer;
import org.apache.rocketmq.spring.core.RocketMQTemplate;
import org.junit.jupiter.api.*;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.support.TransactionTemplate;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;

import java.time.LocalDateTime;

import java.lang.reflect.Method;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Integration test for seckill idempotency: DB unique index prevents duplicate orders.
 * Requires MySQL to be accessible and the unique index to exist on tb_voucher_order.
 */
@SpringBootTest(properties = {
    "hm.db.host=127.0.0.1",
    "hm.db.pw=123456",
    "spring.redis.host=127.0.0.1",
    "spring.redis.port=6379",
    "spring.redis.password=123456",
    "rocketmq.name-server=127.0.0.1:9876"
})
@Import(SeckillIdempotencyTest.MockRocketMqConfig.class)
class SeckillIdempotencyTest {

    @TestConfiguration
    static class MockRocketMqConfig {
        @Bean(name = "rocketMQTemplate")
        RocketMQTemplate rocketMQTemplate() {
            RocketMQTemplate template = Mockito.mock(RocketMQTemplate.class);
            TransactionMQProducer producer = Mockito.mock(TransactionMQProducer.class);
            Mockito.when(template.getProducer()).thenReturn(producer);
            return template;
        }
    }

    @Autowired
    private VoucherOrderServiceImpl voucherOrderService;

    @Autowired
    private SeckillVoucherService seckillVoucherService;

    @Autowired
    private TransactionTemplate transactionTemplate;

    private static final long TEST_USER_ID = 99999L;
    private static final long TEST_VOUCHER_ID = 99999L;

    /**
     * Call deductStockAndSave via reflection since it's package-private.
     */
    private void deductStockAndSave(VoucherOrder order) {
        try {
            Method method = VoucherOrderServiceImpl.class.getDeclaredMethod("deductStockAndSave", VoucherOrder.class);
            method.setAccessible(true);
            method.invoke(voucherOrderService, order);
        } catch (java.lang.reflect.InvocationTargetException e) {
            Throwable target = e.getTargetException();
            if (target instanceof RuntimeException) {
                throw (RuntimeException) target;
            }
            throw new RuntimeException("Failed to invoke deductStockAndSave", target);
        } catch (Exception e) {
            throw new RuntimeException("Failed to invoke deductStockAndSave", e);
        }
    }

    @BeforeEach
    void setUp() {
        try {
            voucherOrderService.remove(
                new QueryWrapper<VoucherOrder>()
                    .eq("user_id", TEST_USER_ID)
            );
        } catch (Exception ignored) {
        }

        // Ensure test seckill stock exists and is reset before each test.
        SeckillVoucher seckillVoucher = new SeckillVoucher();
        seckillVoucher.setVoucherId(TEST_VOUCHER_ID);
        seckillVoucher.setStock(100);
        seckillVoucher.setBeginTime(LocalDateTime.now().minusDays(1));
        seckillVoucher.setEndTime(LocalDateTime.now().plusDays(1));

        boolean updated = seckillVoucherService.update(
            seckillVoucher,
            new QueryWrapper<SeckillVoucher>()
                .eq("voucher_id", TEST_VOUCHER_ID)
        );
        if (!updated) {
            seckillVoucherService.save(seckillVoucher);
        }
    }

    @Test
    @DisplayName("First message should create order successfully")
    void firstMessageShouldCreateOrderSuccessfully() {
        VoucherOrder order = createTestOrder(1L);
        assertDoesNotThrow(() -> voucherOrderService.handleVoucherOrder(order));

        assertEquals(1, currentOrderCount(), "Should have exactly one order");
        assertEquals(99, currentStock(), "Stock should decrease by exactly one");
    }

    @Test
    @DisplayName("Duplicate message should be idempotent — no duplicate order")
    void duplicateMessageShouldBeIdempotent() {
        // First order
        VoucherOrder order1 = createTestOrder(1L);
        voucherOrderService.handleVoucherOrder(order1);

        // Duplicate order (same user, same voucher)
        VoucherOrder order2 = createTestOrder(2L);
        assertThrows(DuplicateSeckillOrderException.class, () -> voucherOrderService.handleVoucherOrder(order2));

        assertEquals(1, currentOrderCount(), "Should have exactly one order after duplicate attempt");
        assertEquals(99, currentStock(), "Duplicate request must not deduct stock again");
    }

    @Test
    @DisplayName("RocketMQ retry with duplicate should not cause duplicate order")
    void rocketMQRetryWithDuplicateShouldSucceed() {
        // First message
        VoucherOrder order1 = createTestOrder(10L);
        voucherOrderService.handleVoucherOrder(order1);

        // Simulate MQ retry (3 times)
        for (int i = 0; i < 3; i++) {
            VoucherOrder retryOrder = createTestOrder(10L + i + 1);
            assertDoesNotThrow(() -> {
                try {
                    voucherOrderService.handleVoucherOrder(retryOrder);
                } catch (DuplicateSeckillOrderException ignored) {
                    // Same as consumer behavior: duplicate is treated as idempotent success.
                }
            });
        }

        assertEquals(1, currentOrderCount(), "Should have exactly one order after retries");
        assertEquals(99, currentStock(), "Retry flow must not deduct stock repeatedly");
    }

    @Test
    @DisplayName("DB unique index fallback should rollback stock on duplicate")
    void duplicateKeyFallbackShouldRollbackStock() {
        VoucherOrder order = createTestOrder(100L);
        voucherOrderService.handleVoucherOrder(order);

        VoucherOrder duplicate = createTestOrder(101L);
        assertThrows(DuplicateSeckillOrderException.class, () ->
            transactionTemplate.executeWithoutResult(status -> deductStockAndSave(duplicate)));

        assertEquals(1, currentOrderCount(), "Fallback path should still keep a single order");
        assertEquals(99, currentStock(), "Stock deduction should be rolled back on duplicate key");
    }

    private long currentOrderCount() {
        return voucherOrderService.count(
            new QueryWrapper<VoucherOrder>()
                .eq("user_id", TEST_USER_ID)
                .eq("voucher_id", TEST_VOUCHER_ID)
        );
    }

    private int currentStock() {
        SeckillVoucher voucher = seckillVoucherService.getById(TEST_VOUCHER_ID);
        assertNotNull(voucher, "Test voucher should exist");
        return voucher.getStock();
    }

    private VoucherOrder createTestOrder(Long orderId) {
        VoucherOrder order = new VoucherOrder();
        order.setId(orderId);
        order.setUserId(TEST_USER_ID);
        order.setVoucherId(TEST_VOUCHER_ID);
        order.setPayType(1);
        order.setStatus(1);
        return order;
    }

    @AfterEach
    void tearDown() {
        try {
            voucherOrderService.remove(
                new QueryWrapper<VoucherOrder>()
                    .eq("user_id", TEST_USER_ID)
            );
        } catch (Exception ignored) {
        }
    }
}
