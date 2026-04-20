package com.sengang.config;

import org.redisson.Redisson;
import org.redisson.api.RedissonClient;
import org.redisson.config.Config;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class RedisConfig {

    @Value("${spring.redis.host}")
    private String redisHost;

    @Value("${spring.redis.port:6379}")
    private int redisPort;

    @Value("${spring.redis.password:}")
    private String redisPassword;

    @Bean
    public RedissonClient redissonClient(){
        //配置类
        Config config = new Config();
        // 跟随 spring.redis.* 配置，避免硬编码环境地址
        String address = "redis://" + redisHost + ":" + redisPort;
        if (redisPassword == null || redisPassword.isEmpty()) {
            config.useSingleServer().setAddress(address);
        } else {
            config.useSingleServer().setAddress(address).setPassword(redisPassword);
        }
        //创建Redisson客户端
        return Redisson.create(config);
    }
}
