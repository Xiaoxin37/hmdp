package com.sengang.cache.message;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

/**
 * 缓存失效广播消息体 (RocketMQ)
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class CacheInvalidateMessage implements Serializable {
    private static final long serialVersionUID = 1L;

    /** Redis key 前缀 */
    private String keyPrefix;

    /** 数据 ID */
    private Long id;

    /** 本地缓存名称 */
    private String localCacheName;

    /** 是否为延迟删除（第二次删除） */
    private boolean delayed;
}
