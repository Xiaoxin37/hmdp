package com.sengang.cache;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 通用缓存记录结构
 * @param <T> 缓存数据类型
 */
@Data
public class CacheRecord<T> {
    /** 缓存数据 */
    private T data;

    /** 逻辑过期时间 */
    private LocalDateTime expireTime;

    /**
     * 静态工厂方法
     */
    public static <T> CacheRecord<T> of(T data, LocalDateTime expireTime) {
        CacheRecord<T> record = new CacheRecord<>();
        record.setData(data);
        record.setExpireTime(expireTime);
        return record;
    }
}
