package com.sengang.listener;

import com.sengang.entity.VoucherOrder;
import com.sengang.exception.DuplicateSeckillOrderException;
import com.sengang.seckill.message.SeckillOrderMessage;
import com.sengang.service.VoucherOrderService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class SeckillOrderConsumerTest {

    private SeckillOrderConsumer consumer;
    private VoucherOrderService voucherOrderService;

    @BeforeEach
    void setUp() {
        consumer = new SeckillOrderConsumer();
        voucherOrderService = mock(VoucherOrderService.class);
        ReflectionTestUtils.setField(consumer, "voucherOrderService", voucherOrderService);
    }

    @Test
    void shouldConsumeSuccessfully() {
        doNothing().when(voucherOrderService).handleVoucherOrder(any(VoucherOrder.class));

        assertDoesNotThrow(() -> consumer.onMessage(new SeckillOrderMessage(1L, 1L, 1L)));
        verify(voucherOrderService).handleVoucherOrder(any(VoucherOrder.class));
    }

    @Test
    void shouldSkipRetryWhenDuplicateOrder() {
        doThrow(new DuplicateSeckillOrderException("duplicate"))
            .when(voucherOrderService).handleVoucherOrder(any(VoucherOrder.class));

        assertDoesNotThrow(() -> consumer.onMessage(new SeckillOrderMessage(2L, 2L, 2L)));
        verify(voucherOrderService).handleVoucherOrder(any(VoucherOrder.class));
    }

    @Test
    void shouldTriggerRetryWhenNonDuplicateFailure() {
        doThrow(new IllegalStateException("库存不足"))
            .when(voucherOrderService).handleVoucherOrder(any(VoucherOrder.class));

        assertThrows(RuntimeException.class,
            () -> consumer.onMessage(new SeckillOrderMessage(3L, 3L, 3L)));
        verify(voucherOrderService).handleVoucherOrder(any(VoucherOrder.class));
    }
}
