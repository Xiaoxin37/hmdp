package com.sengang.listener;

import com.sengang.exception.DuplicateSeckillOrderException;
import com.sengang.seckill.message.SeckillOrderMessage;
import com.sengang.service.VoucherOrderService;
import lombok.extern.slf4j.Slf4j;
import org.apache.rocketmq.spring.annotation.RocketMQMessageListener;
import org.apache.rocketmq.spring.core.RocketMQListener;
import org.springframework.stereotype.Component;

import javax.annotation.Resource;

import static com.sengang.utils.MqConstants.*;

/**
 * 秒杀订单 RocketMQ 消费者 (D-03, SECK-02)
 * <p>
 * 消费失败自动重试 3 次，按指数递增间隔（1s、5s、10s）
 * 仍失败则转入死信 Topic，由 SeckillDeadLetterConsumer 处理
 */
@Component
@Slf4j
@RocketMQMessageListener(
    topic = SECKILL_ORDER_TOPIC,
    consumerGroup = SECKILL_ORDER_CONSUMER_GROUP,
    selectorExpression = SECKILL_ORDER_TAG,
    maxReconsumeTimes = 3
)
public class SeckillOrderConsumer implements RocketMQListener<SeckillOrderMessage> {

    @Resource
    private VoucherOrderService voucherOrderService;

    @Override
    public void onMessage(SeckillOrderMessage orderMsg) {
        log.info("收到秒杀订单消息: orderId={}, userId={}, voucherId={}",
            orderMsg.getOrderId(), orderMsg.getUserId(), orderMsg.getVoucherId());
        try {
            voucherOrderService.handleVoucherOrder(orderMsg.toVoucherOrder());
            log.info("消费成功: orderId={}", orderMsg.getOrderId());
        } catch (DuplicateSeckillOrderException e) {
            log.warn("幂等拦截（重复下单）: orderId={}, reason={}",
                orderMsg.getOrderId(), e.getMessage());
        } catch (Exception e) {
            log.error("订单消费失败，触发重试: orderId={}", orderMsg.getOrderId(), e);
            throw new RuntimeException(e);
        }
    }
}
