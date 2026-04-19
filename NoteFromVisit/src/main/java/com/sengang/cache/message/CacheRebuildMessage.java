package com.sengang.cache.message;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

/**
 * 缓存重建消息体 (RocketMQ)
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class CacheRebuildMessage implements Serializable {
    private static final long serialVersionUID = 1L;

    /** Redis key 前缀，如 "cache:shop:" */
    private String keyPrefix;

    /** 数据 ID */
    private Long id;

    /** 缓存策略名称（用于多策略场景） */
    private String policyName;
}
