package com.sengang.service.impl;

import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.sengang.dto.Result;
import com.sengang.entity.VoucherOrder;
import com.sengang.seckill.message.SeckillOrderMessage;
import com.sengang.service.SeckillVoucherService;
import com.sengang.service.VoucherOrderService;
import com.sengang.mapper.VoucherOrderMapper;
import com.sengang.service.VoucherService;
import com.sengang.utils.MqConstants;
import com.sengang.utils.RedisIdWorker;
import com.sengang.utils.UserHolder;
import lombok.extern.slf4j.Slf4j;
import org.apache.rocketmq.client.producer.LocalTransactionState;
import org.apache.rocketmq.client.producer.SendResult;
import org.apache.rocketmq.client.producer.TransactionSendResult;
import org.apache.rocketmq.spring.core.RocketMQTemplate;
import org.apache.rocketmq.spring.support.RocketMQHeaders;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.context.annotation.Lazy;
import org.springframework.messaging.Message;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.data.redis.core.StringRedisTemplate;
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
    private RedissonClient redissonClient;
    @Resource
    private RocketMQTemplate rocketMQTemplate;

    @Resource
    @Lazy
    private VoucherOrderService self;
    /***
     * @description: TODO :创建数据库订单
     * @params: [voucherOrder]
     * @return: void
     * @author: SenGang
     */

    public void handleVoucherOrder(VoucherOrder voucherOrder) {
        Long userId = voucherOrder.getUserId();
        //获取分布式锁对象
        RLock lock = redissonClient.getLock("lock:order:" + userId);
        //尝试获取锁
        boolean isLock = lock.tryLock();
        //判断是否获取锁成功
        if (!isLock) {
            //获取锁失败
            log.error("获取锁失败");
            return;
        }
        try {
            // 使用 self 自注入调用，保持 @Transactional AOP 代理生效
            self.createVoucherOrder(voucherOrder);

        } catch (IllegalStateException e) {
            throw new RuntimeException(e);
        } finally {
            lock.unlock();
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
     * @description: TODO :加了Aop增强！！事务@Transaction用的是Aop增强！乐观锁CAS解决超卖
     * @params: [voucherId, userId]
     * @author: SenGang
     * @param voucherOrder
     */
    @Transactional
    public void createVoucherOrder(VoucherOrder voucherOrder) {
        Long userId = voucherOrder.getUserId();
        Long voucherId = voucherOrder.getVoucherId();
        //获得买该秒杀券的该用户的数量
        Integer count = query().eq("voucher_id", voucherId).eq("user_id", userId).count();
        //如果大于1，就拒绝购买
        if (count > 0) {
            log.error("用户重复购买");
            return ;
        }
        // 5.扣减库存
        // TODO:乐观锁CAS解决超卖
        boolean success = seckillVoucherService.update()
                .setSql("stock = stock-1")//对应sql -> set stock = stock - 1
                .eq("voucher_id", voucherId)// where voucher_id = #{voucherId}
                .gt("stock", 0)// and stock > 0 TODO：MySQL事务具有隔离性,当stock=1,读后写/写后读 只能有一个事务完成
                .update();
        if (!success){
            //库存不足
            log.error("库存不足");
            return ;
        }
        // 6.创建订单
        save(voucherOrder);
    }
}



