package com.sengang.seckill;

import com.sengang.entity.VoucherOrder;
import com.sengang.service.impl.VoucherOrderServiceImpl;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.lang.reflect.Method;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Integration test for seckill idempotency: DB unique index prevents duplicate orders.
 * Requires MySQL to be accessible and the unique index to exist on tb_voucher_order.
 */
@SpringBootTest
class SeckillIdempotencyTest {

    @Autowired
    private VoucherOrderServiceImpl voucherOrderService;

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
        } catch (Exception e) {
            throw new RuntimeException("Failed to invoke deductStockAndSave", e);
        }
    }

    @BeforeEach
    void setUp() {
        try {
            voucherOrderService.remove(
                com.baomidou.mybatisplus.core.toolkit.Wrappers.<VoucherOrder>lambdaQuery()
                    .eq(VoucherOrder::getUserId, TEST_USER_ID)
            );
        } catch (Exception ignored) {
        }
    }

    @Test
    @DisplayName("First message should create order successfully")
    void firstMessageShouldCreateOrderSuccessfully() {
        VoucherOrder order = createTestOrder(1L);
        assertDoesNotThrow(() -> deductStockAndSave(order));

        long count = voucherOrderService.count(
            com.baomidou.mybatisplus.core.toolkit.Wrappers.<VoucherOrder>lambdaQuery()
                .eq(VoucherOrder::getUserId, TEST_USER_ID)
                .eq(VoucherOrder::getVoucherId, TEST_VOUCHER_ID)
        );
        assertEquals(1, count, "Should have exactly one order");
    }

    @Test
    @DisplayName("Duplicate message should be idempotent — no duplicate order")
    void duplicateMessageShouldBeIdempotent() {
        // First order
        VoucherOrder order1 = createTestOrder(1L);
        deductStockAndSave(order1);

        // Duplicate order (same user, same voucher)
        VoucherOrder order2 = createTestOrder(2L);
        assertDoesNotThrow(() -> deductStockAndSave(order2));

        long count = voucherOrderService.count(
            com.baomidou.mybatisplus.core.toolkit.Wrappers.<VoucherOrder>lambdaQuery()
                .eq(VoucherOrder::getUserId, TEST_USER_ID)
                .eq(VoucherOrder::getVoucherId, TEST_VOUCHER_ID)
        );
        assertEquals(1, count, "Should have exactly one order after duplicate attempt");
    }

    @Test
    @DisplayName("RocketMQ retry with duplicate should not cause duplicate order")
    void rocketMQRetryWithDuplicateShouldSucceed() {
        // First message
        VoucherOrder order1 = createTestOrder(10L);
        deductStockAndSave(order1);

        // Simulate MQ retry (3 times)
        for (int i = 0; i < 3; i++) {
            VoucherOrder retryOrder = createTestOrder(10L + i + 1);
            assertDoesNotThrow(() -> deductStockAndSave(retryOrder));
        }

        long count = voucherOrderService.count(
            com.baomidou.mybatisplus.core.toolkit.Wrappers.<VoucherOrder>lambdaQuery()
                .eq(VoucherOrder::getUserId, TEST_USER_ID)
                .eq(VoucherOrder::getVoucherId, TEST_VOUCHER_ID)
        );
        assertEquals(1, count, "Should have exactly one order after retries");
    }

    @Test
    @DisplayName("DuplicateKeyException is caught — does not propagate")
    void duplicateKeyExceptionIsCaughtAndLogged() {
        VoucherOrder order = createTestOrder(100L);
        deductStockAndSave(order);

        // Second call should not throw — DuplicateKeyException is caught
        VoucherOrder duplicate = createTestOrder(101L);
        assertDoesNotThrow(() -> deductStockAndSave(duplicate),
            "DuplicateKeyException should be caught and not propagated");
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
                com.baomidou.mybatisplus.core.toolkit.Wrappers.<VoucherOrder>lambdaQuery()
                    .eq(VoucherOrder::getUserId, TEST_USER_ID)
            );
        } catch (Exception ignored) {
        }
    }
}
