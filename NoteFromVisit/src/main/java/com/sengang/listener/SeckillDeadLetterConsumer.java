package com.sengang.listener;

import com.sengang.seckill.message.SeckillOrderMessage;
import lombok.extern.slf4j.Slf4j;
import org.apache.rocketmq.spring.annotation.RocketMQMessageListener;
import org.apache.rocketmq.spring.core.RocketMQListener;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import javax.annotation.Resource;

import static com.sengang.utils.MqConstants.*;
import static com.sengang.utils.RedisConstants.*;

/**
 * 秒杀死信 RocketMQ 消费者 (D-03, D-08, D-09)
 * <p>
 * 消费 3 次重试仍失败的消息，执行:
 * 1. 记录详细日志 (D-08)
 * 2. 触发告警，人工介入处理 (D-08)
 * 3. 执行 srem 补偿，清理一人一单标记 (D-09)
 * 4. 清理临时订单标记 (D-05)
 */
@Component
@Slf4j
@RocketMQMessageListener(
    topic = "%DLQ%" + SECKILL_ORDER_CONSUMER_GROUP,
    consumerGroup = SECKILL_DLQ_CONSUMER_GROUP
)
public class SeckillDeadLetterConsumer implements RocketMQListener<SeckillOrderMessage> {

    @Resource
    private StringRedisTemplate stringRedisTemplate;

    @Override
    public void onMessage(SeckillOrderMessage orderMsg) {
        log.error("===== 秒杀订单进入死信 ===== orderId={}, userId={}, voucherId={}",
            orderMsg.getOrderId(), orderMsg.getUserId(), orderMsg.getVoucherId());

        // D-09: 执行 srem 补偿，清理一人一单标记
        String orderKey = SECKILL_ORDER_KEY_PREFIX + orderMsg.getVoucherId();
        stringRedisTemplate.opsForSet().remove(orderKey, orderMsg.getUserId().toString());
        log.warn("死信补偿：已清理一人一单标记: orderKey={}, userId={}",
            orderKey, orderMsg.getUserId());

        // D-05: 清理临时订单标记 (seckill:order:{voucherId}:{userId}:pending)
        String pendingKey = SECKILL_PENDING_KEY_PREFIX
            + orderMsg.getVoucherId() + ":"
            + orderMsg.getUserId() + ":pending";
        stringRedisTemplate.delete(pendingKey);
        log.warn("死信补偿：已清理临时订单标记: pendingKey={}", pendingKey);

        // D-08: 触发告警，人工介入处理
        // 当前仅记录日志，后续可接入告警系统
        log.error("死信订单需人工介入处理: orderId={}", orderMsg.getOrderId());
    }
}