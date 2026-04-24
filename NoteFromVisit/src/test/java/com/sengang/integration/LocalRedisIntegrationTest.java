package com.sengang.integration;

import cn.hutool.json.JSONUtil;
import com.sengang.entity.Shop;
import com.sengang.utils.RedisData;
import org.junit.jupiter.api.*;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 集成测试：使用本地 Docker Redis 验证缓存读写
 * 运行前确保：docker run -d --name redis-test -p 6379:6379 redis:latest
 */
class LocalRedisIntegrationTest {

    private static StringRedisTemplate redisTemplate;
    private static final String CACHE_SHOP_KEY = "cache:shop:";
    private static boolean redisAvailable = false;

    @BeforeAll
    static void setUp() {
        try {
            RedisStandaloneConfiguration config = new RedisStandaloneConfiguration("localhost", 6379);
            LettuceConnectionFactory factory = new LettuceConnectionFactory(config);
            factory.afterPropertiesSet();
            redisTemplate = new StringRedisTemplate(factory);
            redisTemplate.getConnectionFactory().getConnection().ping();
            redisTemplate.getConnectionFactory().getConnection().flushAll();
            redisAvailable = true;
        } catch (Exception e) {
            redisAvailable = false;
            System.out.println("Local Redis not available, integration tests will be skipped: " + e.getMessage());
        }
    }

    @BeforeEach
    void checkRedisAvailability() {
        Assumptions.assumeTrue(redisAvailable, "Local Redis not available, skipping integration test");
    }

    @Test
    void shouldWriteAndReadRedisData() {
        // Given: 构造带逻辑过期的缓存数据
        Shop shop = new Shop();
        shop.setId(100L);
        shop.setName("Integration Test Shop");
        
        RedisData redisData = new RedisData();
        redisData.setData(shop);
        redisData.setExpireTime(LocalDateTime.now().plusHours(1));
        
        String key = CACHE_SHOP_KEY + 100L;
        String json = JSONUtil.toJsonStr(redisData);
        
        // When: 写入 Redis
        redisTemplate.opsForValue().set(key, json);
        
        // Then: 读取并验证
        String retrieved = redisTemplate.opsForValue().get(key);
        assertNotNull(retrieved);
        assertTrue(retrieved.contains("Integration Test Shop"));
        
        System.out.println("✓ Redis 写入读取验证通过");
    }

    @Test
    void shouldDetectLogicalExpiration() {
        // Given: 已过期的缓存数据
        Shop shop = new Shop();
        shop.setId(200L);
        shop.setName("Expired Shop");
        
        RedisData redisData = new RedisData();
        redisData.setData(shop);
        redisData.setExpireTime(LocalDateTime.now().minusHours(1)); // 已过期
        
        String key = CACHE_SHOP_KEY + 200L;
        redisTemplate.opsForValue().set(key, JSONUtil.toJsonStr(redisData));
        
        // When: 读取并反序列化
        String json = redisTemplate.opsForValue().get(key);
        RedisData retrieved = JSONUtil.toBean(json, RedisData.class);
        
        // Then: 检测过期
        assertTrue(retrieved.getExpireTime().isBefore(LocalDateTime.now()));
        System.out.println("✓ 逻辑过期检测验证通过");
    }

    @Test
    void shouldHandleNullCache() {
        // Given: 空值缓存
        String key = CACHE_SHOP_KEY + 999L;
        redisTemplate.opsForValue().set(key, "");
        
        // When: 读取空值
        String value = redisTemplate.opsForValue().get(key);
        
        // Then: 空值返回空字符串
        assertEquals("", value);
        System.out.println("✓ 空值缓存验证通过");
    }

    @AfterAll
    static void tearDown() {
        // 清理测试数据（仅在可用时）
        if (redisAvailable && redisTemplate != null) {
            try {
                redisTemplate.getConnectionFactory().getConnection().flushAll();
            } catch (Exception ignored) {
                // 环境不可用时已在前置阶段 skip，不应因清理失败影响结果
            }
        }
    }
}
