package com.sengang.seckill.message;

import com.sengang.entity.VoucherOrder;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

/**
 * 秒杀订单消息体 (RocketMQ)
 * <p>
 * D-06: 订单 ID 在 Lua 预检前通过 RedisIdWorker 生成
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class SeckillOrderMessage implements Serializable {
    private static final long serialVersionUID = 1L;

    /** 订单 ID（全局唯一，由 RedisIdWorker 生成） */
    private Long orderId;

    /** 用户 ID */
    private Long userId;

    /** 优惠券 ID */
    private Long voucherId;

    /**
     * 从 VoucherOrder 实体创建消息体
     */
    public static SeckillOrderMessage from(VoucherOrder order) {
        return new SeckillOrderMessage(
            order.getId(),
            order.getUserId(),
            order.getVoucherId()
        );
    }

    /**
     * 转换为 VoucherOrder 实体（消费端使用）
     */
    public VoucherOrder toVoucherOrder() {
        VoucherOrder order = new VoucherOrder();
        order.setId(this.orderId);
        order.setUserId(this.userId);
        order.setVoucherId(this.voucherId);
        return order;
    }
}
