package com.sengang.config;

import org.apache.rocketmq.spring.autoconfigure.RocketMQAutoConfiguration;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

/**
 * RocketMQ 配置类 (D-02)
 * RocketMQ 配置由 application.yaml 中的 rocketmq.name-server 等属性注入
 */
@Configuration
@Import(RocketMQAutoConfiguration.class)
public class RocketMqConfig {
    // RocketMQ 配置由 application.yaml 中的 rocketmq.name-server 等属性注入
}