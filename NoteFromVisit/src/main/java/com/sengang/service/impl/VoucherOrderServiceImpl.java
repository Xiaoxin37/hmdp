package com.sengang.service.impl;

import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.sengang.dto.Result;
import com.sengang.entity.VoucherOrder;
import com.sengang.exception.DuplicateSeckillOrderException;
import com.sengang.seckill.message.SeckillOrderMessage;
import com.sengang.service.SeckillVoucherService;
import com.sengang.service.VoucherOrderService;
import com.sengang.mapper.VoucherOrderMapper;
import com.sengang.service.VoucherService;
import com.sengang.utils.LockTemplate;
import com.sengang.utils.MqConstants;
import com.sengang.utils.RedisIdWorker;
import com.sengang.utils.UserHolder;
import lombok.extern.slf4j.Slf4j;
import org.apache.rocketmq.client.producer.LocalTransactionState;
import org.apache.rocketmq.client.producer.SendResult;
import org.apache.rocketmq.client.producer.TransactionSendResult;
import org.apache.rocketmq.spring.core.RocketMQTemplate;
import org.apache.rocketmq.spring.support.RocketMQHeaders;
import org.springframework.context.annotation.Lazy;
import org.springframework.messaging.Message;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.annotation.Resource;

/**
 * @author SenGang
 * @description 针对表【tb_voucher_order】的数据库操作Service实现
 * @createDate 2024-04-10 14:48:45
 */
@Service
@Slf4j
public class VoucherOrderServiceImpl extends ServiceImpl<VoucherOrderMapper, VoucherOrder>
        implements VoucherOrderService {
    @Resource
    private SeckillVoucherService seckillVoucherService;
    @Resource
    private RedisIdWorker redisIdWorker;
    @Resource
    private VoucherService voucherService;
    @Resource
    private StringRedisTemplate stringRedisTemplate;
    @Resource
    private LockTemplate lockTemplate;
    @Resource
    private RocketMQTemplate rocketMQTemplate;

    @Resource
    @Lazy
    private VoucherOrderService self;
    /***
     * @description: TODO :使用LockTemplate统一锁管理，支持看门狗自动续期 + 可重入
     * @params: [voucherOrder]
     * @return: void
     * @author: SenGang
     */
    public void handleVoucherOrder(VoucherOrder voucherOrder) {
        Long userId = voucherOrder.getUserId();
        String lockKey = "lock:order:" + userId;
        log.info("获取订单锁: userId={}", userId);
        try {
            lockTemplate.executeWithLock(lockKey, () -> {
                self.checkOneOrder(voucherOrder);
            });
        } finally {
            log.info("释放订单锁: userId={}", userId);
        }
    }

    /**
     * 检查用户是否已购买过该券，通过则扣减库存并保存订单
     */
    @Transactional
    public void checkOneOrder(VoucherOrder voucherOrder) {
        Long userId = voucherOrder.getUserId();
        Long voucherId = voucherOrder.getVoucherId();
        Integer count = query().eq("voucher_id", voucherId).eq("user_id", userId).count();
        if (count > 0) {
            log.error("用户重复购买: userId={}, voucherId={}", userId, voucherId);
            throw new DuplicateSeckillOrderException("用户已购买过该券");
        }
        deductStockAndSave(voucherOrder);
    }

    /**
     * 扣减库存并创建订单
     */
    void deductStockAndSave(VoucherOrder voucherOrder) {
        Long voucherId = voucherOrder.getVoucherId();
        Long userId = voucherOrder.getUserId();
        log.info("扣减库存: voucherId={}", voucherId);
        boolean success = seckillVoucherService.update()
                .setSql("stock = stock-1")
                .eq("voucher_id", voucherId)
                .gt("stock", 0)
                .update();
        if (!success) {
            log.error("库存不足: voucherId={}", voucherId);
            throw new IllegalStateException("库存不足");
        }
        try {
            save(voucherOrder);
            log.info("订单创建成功: userId={}, voucherId={}", userId, voucherId);
        } catch (DuplicateKeyException e) {
            // 唯一索引冲突必须抛出触发事务回滚，避免“扣库存成功但订单插入失败”
            // 消费端会对 DuplicateSeckillOrderException 做幂等确认，不触发重试
            log.warn("订单唯一索引冲突，回滚事务并按幂等处理: userId={}, voucherId={}", userId, voucherId, e);
            throw new DuplicateSeckillOrderException("用户已购买过该券", e);
        }
    }

    @Override
    public Result seckillVoucher(Long voucherId) {
        Long userId = UserHolder.getUser().getId();
        // D-06: 订单 ID 在 Lua 预检前生成
        Long orderId = redisIdWorker.nextId("order");

        // 构建秒杀订单消息体
        SeckillOrderMessage orderMsg = new SeckillOrderMessage(orderId, userId, voucherId);

        // D-04: 使用 RocketMQ 半消息投递
        // 半消息先发送到 Broker，Broker 回调 TransactionListener 执行本地事务（Lua 预检）
        Message<SeckillOrderMessage> message = MessageBuilder.withPayload(orderMsg)
            .setHeader(RocketMQHeaders.TRANSACTION_ID, orderId.toString())
            .build();

        try {
            SendResult sendResult = rocketMQTemplate.sendMessageInTransaction(
                MqConstants.SECKILL_ORDER_TOPIC + ":" + MqConstants.SECKILL_ORDER_TAG,
                message,
                orderMsg
            );
            log.info("秒杀半消息发送结果: orderId={}, sendStatus={}", orderId, sendResult.getSendStatus());

            if (sendResult instanceof TransactionSendResult) {
                LocalTransactionState txState = ((TransactionSendResult) sendResult).getLocalTransactionState();
                if (txState == LocalTransactionState.ROLLBACK_MESSAGE) {
                    return Result.fail("库存不足或不能重复下单");
                }
                if (txState == LocalTransactionState.UNKNOW) {
                    return Result.fail("系统繁忙，请稍后重试");
                }
            }
        } catch (Exception e) {
            log.error("秒杀半消息发送失败: orderId={}, voucherId={}, userId={}",
                orderId, voucherId, userId, e);
            return Result.fail("系统繁忙，请稍后重试");
        }

        // SECK-03: 请求线程只负责资格裁决（在 TransactionListener 中）与消息投递
        return Result.ok(orderId);
    }

    /***
     * @description: TODO :创建数据库订单（已由checkOneOrder + deductStockAndSave替代）
     * @deprecated 使用 checkOneOrder 替代
     */
    @Deprecated
    @Transactional
    public void createVoucherOrder(VoucherOrder voucherOrder) {
        checkOneOrder(voucherOrder);
    }
}
