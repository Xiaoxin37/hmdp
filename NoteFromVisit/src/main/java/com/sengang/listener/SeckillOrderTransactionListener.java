package com.sengang.listener;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sengang.seckill.message.SeckillOrderMessage;
import lombok.extern.slf4j.Slf4j;
import org.apache.rocketmq.spring.annotation.RocketMQTransactionListener;
import org.apache.rocketmq.spring.core.RocketMQLocalTransactionListener;
import org.apache.rocketmq.spring.core.RocketMQLocalTransactionState;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.core.io.ClassPathResource;
import org.springframework.messaging.Message;
import org.springframework.stereotype.Component;

import javax.annotation.Resource;
import java.util.Collections;
import java.util.concurrent.TimeUnit;

import static com.sengang.utils.RedisConstants.*;

/**
 * 秒杀订单 RocketMQ 事务消息监听器 (D-04, D-05, D-09)
 * <p>
 * executeLocalTransaction: 执行 Lua 预检，成功则写临时订单标记，返回 COMMIT
 * checkLocalTransaction: 查 Redis 临时标记判断事务状态，不存在则 ROLLBACK + srem 补偿
 */
@Component
@RocketMQTransactionListener
@Slf4j
public class SeckillOrderTransactionListener implements RocketMQLocalTransactionListener {

    @Resource
    private StringRedisTemplate stringRedisTemplate;
    @Resource
    private ObjectMapper objectMapper;

    private static final DefaultRedisScript<Long> SECKILL_SCRIPT;
    static {
        SECKILL_SCRIPT = new DefaultRedisScript<>();
        SECKILL_SCRIPT.setLocation(new ClassPathResource("seckill.lua"));
        SECKILL_SCRIPT.setResultType(Long.class);
    }

    /**
     * 执行本地事务：Lua 预检 + 临时订单标记 (D-04, D-05)
     * <p>
     * 1. 执行 Lua 脚本（库存扣减 + sadd 一人一单标记）
     * 2. Lua 成功(返回0) -> 写 Redis 临时订单标记，返回 COMMIT
     * 3. Lua 失败(返回1或2) -> 返回 ROLLBACK
     * 4. 异常 -> 返回 UNKNOWN（触发回查）
     */
    @Override
    public RocketMQLocalTransactionState executeLocalTransaction(Message msg, Object arg) {
        SeckillOrderMessage orderMsg = resolveOrderMessage(msg, arg);
        if (orderMsg == null) {
            return RocketMQLocalTransactionState.ROLLBACK;
        }

        try {
            // 执行 Lua 预检 (D-04)
            Long result = stringRedisTemplate.execute(
                SECKILL_SCRIPT,
                Collections.emptyList(),
                orderMsg.getVoucherId().toString(),
                orderMsg.getUserId().toString(),
                orderMsg.getOrderId().toString()
            );

            if (result != null && result == 0) {
                // Lua 成功，写临时订单标记 (D-05)
                // Key structure per D-05: seckill:order:{voucherId}:{userId}:pending
                String pendingKey = SECKILL_PENDING_KEY_PREFIX
                    + orderMsg.getVoucherId() + ":"
                    + orderMsg.getUserId() + ":pending";
                stringRedisTemplate.opsForValue().set(
                    pendingKey, "1", SECKILL_PENDING_TTL_MINUTES, TimeUnit.MINUTES);
                log.info("Lua 预检成功，临时订单标记已写入: pendingKey={}", pendingKey);
                return RocketMQLocalTransactionState.COMMIT;
            } else {
                log.warn("Lua 预检失败: voucherId={}, userId={}, result={}",
                    orderMsg.getVoucherId(), orderMsg.getUserId(), result);
                return RocketMQLocalTransactionState.ROLLBACK;
            }
        } catch (Exception e) {
            log.error("executeLocalTransaction 异常: voucherId={}, userId={}",
                orderMsg.getVoucherId(), orderMsg.getUserId(), e);
            return RocketMQLocalTransactionState.UNKNOWN;
        }
    }

    /**
     * 回查本地事务状态 (D-05, D-09)
     * <p>
     * 1. 查 Redis 临时订单标记 (key = seckill:order:{voucherId}:{userId}:pending)
     * 2. 标记存在 -> COMMIT
     * 3. 标记不存在 -> ROLLBACK + 执行 srem 补偿清理一人一单标记 (D-09)
     */
    @Override
    public RocketMQLocalTransactionState checkLocalTransaction(Message msg) {
        SeckillOrderMessage orderMsg = resolveOrderMessage(msg, null);
        if (orderMsg == null) {
            return RocketMQLocalTransactionState.ROLLBACK;
        }

        // Key structure per D-05: seckill:order:{voucherId}:{userId}:pending
        String pendingKey = SECKILL_PENDING_KEY_PREFIX
            + orderMsg.getVoucherId() + ":"
            + orderMsg.getUserId() + ":pending";
        String pending = stringRedisTemplate.opsForValue().get(pendingKey);

        if (pending != null) {
            log.info("回查成功，临时标记存在: pendingKey={}", pendingKey);
            return RocketMQLocalTransactionState.COMMIT;
        }

        // 回查失败，执行 srem 补偿清理一人一单标记 (D-09)
        String orderKey = SECKILL_ORDER_KEY_PREFIX + orderMsg.getVoucherId();
        stringRedisTemplate.opsForSet().remove(orderKey, orderMsg.getUserId().toString());
        log.warn("回查失败，已清理一人一单标记: orderKey={}, userId={}",
            orderKey, orderMsg.getUserId());

        return RocketMQLocalTransactionState.ROLLBACK;
    }

    private SeckillOrderMessage resolveOrderMessage(Message msg, Object arg) {
        try {
            if (arg instanceof SeckillOrderMessage) {
                return (SeckillOrderMessage) arg;
            }
            Object payload = msg.getPayload();
            if (payload instanceof SeckillOrderMessage) {
                return (SeckillOrderMessage) payload;
            }
            if (payload instanceof byte[]) {
                return objectMapper.readValue((byte[]) payload, SeckillOrderMessage.class);
            }
            if (payload instanceof String) {
                return objectMapper.readValue((String) payload, SeckillOrderMessage.class);
            }
            log.error("事务消息体类型不支持: payloadType={}, argType={}",
                payload == null ? "null" : payload.getClass().getName(),
                arg == null ? "null" : arg.getClass().getName());
        } catch (Exception e) {
            log.error("事务消息体解析失败", e);
        }
        return null;
    }
}
