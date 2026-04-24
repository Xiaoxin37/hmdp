package com.sengang.exception;

/**
 * 秒杀重复下单业务异常。
 * 用于消费端区分“幂等重复”与“需重试失败”。
 */
public class DuplicateSeckillOrderException extends RuntimeException {

    public DuplicateSeckillOrderException(String message) {
        super(message);
    }

    public DuplicateSeckillOrderException(String message, Throwable cause) {
        super(message, cause);
    }
}
