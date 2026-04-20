# Phase 4: Reentrant Locking and Idempotency - Pattern Map

**Mapped:** 2026-04-20
**Files analyzed:** 8 (4 new/modified source files, 4 test files)
**Analogs found:** 7 / 8

## File Classification

| New/Modified File | Role | Data Flow | Closest Analog | Match Quality |
|-------------------|------|-----------|----------------|---------------|
| `NoteFromVisit/src/main/java/com/sengang/utils/LockTemplate.java` | utility | request-response | `SimpleRedisLock.java` | exact |
| `NoteFromVisit/src/main/java/com/sengang/service/impl/VoucherOrderServiceImpl.java` | service | CRUD, event-driven | (self - modification) | n/a |
| `NoteFromVisit/src/main/java/com/sengang/listener/SeckillOrderConsumer.java` | listener | event-driven | (self - modification) | n/a |
| `NoteFromVisit/src/main/resources/db/hmdp.sql` | migration | batch | (self - modification) | n/a |
| `NoteFromVisit/src/test/java/com/sengang/utils/LockTemplateTest.java` | test | unit-test | `SeckillLuaTest.java` | exact |
| `NoteFromVisit/src/test/java/com/sengang/seckill/SeckillIdempotencyTest.java` | test | integration | `LocalRedisIntegrationTest.java` | exact |
| `NoteFromVisit/src/test/java/com/sengang/seckill/WatchdogRenewalTest.java` | test | integration | `LocalRedisIntegrationTest.java` | role-match |
| `NoteFromVisit/src/test/java/com/sengang/seckill/SeckillConcurrencyTest.java` | test | integration | `LocalRedisIntegrationTest.java` | role-match |

## Pattern Assignments

### `NoteFromVisit/src/main/java/com/sengang/utils/LockTemplate.java` (utility, request-response)

**Analog:** `NoteFromVisit/src/main/java/com/sengang/utils/SimpleRedisLock.java`

**Imports pattern** (lines 1-13 from SimpleRedisLock.java):
```java
package com.sengang.utils;

import cn.hutool.core.lang.UUID;
import cn.hutool.core.util.BooleanUtil;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;

import java.util.Collections;
import java.util.concurrent.TimeUnit;
```

**Component annotation pattern** (from RedisIdWorker.java lines 11-13):
```java
@Component
public class RedisIdWorker {
    @Resource
    private StringRedisTemplate stringRedisTemplate;
```

**Lock interface pattern** (from ILock.java lines 1-15):
```java
package com.sengang.utils;

public interface ILock {
    /***
     * @description: TODO :尝试获取锁
     * @params: [expireTime：锁过期时间]
     * @return: boolean
     * @author: SenGang
     */
    boolean tryLock(Long expireTime);
    /***
     * @description: TODO :释放锁
     */
    void unLock();
}
```

**Redisson lock usage pattern** (from VoucherOrderServiceImpl.java lines 63-84):
```java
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
```

**Expected LockTemplate pattern (from RESEARCH.md):**
```java
@Component
public class LockTemplate {
    @Resource
    private RedissonClient redissonClient;

    public void executeWithLock(String lockKey, Runnable task) {
        RLock lock = redissonClient.getLock(lockKey);
        boolean isLock = lock.tryLock(0, -1, TimeUnit.SECONDS);
        
        if (!isLock) {
            throw new RuntimeException("获取锁失败: " + lockKey);
        }
        
        try {
            task.run();
        } finally {
            lock.unlock();
        }
    }
    
    // 支持有返回值的任务
    public <T> T executeWithLock(String lockKey, Supplier<T> task) {
        RLock lock = redissonClient.getLock(lockKey);
        boolean isLock = lock.tryLock(0, -1, TimeUnit.SECONDS);
        
        if (!isLock) {
            throw new RuntimeException("获取锁失败: " + lockKey);
        }
        
        try {
            return task.get();
        } finally {
            lock.unlock();
        }
    }
}
```

---

### `NoteFromVisit/src/main/java/com/sengang/service/impl/VoucherOrderServiceImpl.java` (service, CRUD, event-driven)

**Analog:** Self-modification - existing file provides baseline

**Current imports pattern** (lines 1-29):
```java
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
```

**Self-injection pattern for @Transactional AOP** (lines 53-55):
```java
@Resource
@Lazy
private VoucherOrderService self;
```

**Current createVoucherOrder method (to be split)** (lines 134-159):
```java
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
```

**Expected method split pattern (from RESEARCH.md):**
```java
// D-02: 可重入调用链 - handleVoucherOrder 已持有锁
public void handleVoucherOrder(VoucherOrder voucherOrder) {
    Long userId = voucherOrder.getUserId();
    String lockKey = "lock:order:" + userId;
    
    // D-11: 使用 LockTemplate 统一入口
    lockTemplate.executeWithLock(lockKey, () -> {
        self.checkOneOrder(voucherOrder);
    });
}

@Transactional
public void checkOneOrder(VoucherOrder voucherOrder) {
    // 幂等校验：Lua sadd 标记已在 TransactionListener 中写入
    // 调用 deductStockAndSave 继续处理
    deductStockAndSave(voucherOrder);
}

@Transactional
public void deductStockAndSave(VoucherOrder voucherOrder) {
    // 1. 扣减库存（乐观锁 CAS）
    boolean success = seckillVoucherService.update()
        .setSql("stock = stock - 1")
        .eq("voucher_id", voucherId)
        .gt("stock", 0)
        .update();
    
    // 2. 插入订单记录（触发唯一索引校验）
    try {
        save(voucherOrder);
    } catch (DuplicateKeyException e) {
        // D-08: 捕获联合唯一索引冲突，幂等跳过
        log.warn("用户已下单，幂等跳过: userId={}, voucherId={}", userId, voucherId);
    }
}
```

---

### `NoteFromVisit/src/main/java/com/sengang/listener/SeckillOrderConsumer.java` (listener, event-driven)

**Analog:** Self-modification - existing file provides baseline

**Current imports pattern** (lines 1-12):
```java
package com.sengang.listener;

import com.sengang.seckill.message.SeckillOrderMessage;
import com.sengang.service.VoucherOrderService;
import lombok.extern.slf4j.Slf4j;
import org.apache.rocketmq.spring.annotation.RocketMQMessageListener;
import org.apache.rocketmq.spring.core.RocketMQListener;
import org.springframework.stereotype.Component;

import javax.annotation.Resource;

import static com.sengang.utils.MqConstants.*;
```

**Consumer annotation pattern** (lines 20-27):
```java
@Component
@Slf4j
@RocketMQMessageListener(
    topic = SECKILL_ORDER_TOPIC,
    consumerGroup = SECKILL_ORDER_CONSUMER_GROUP,
    selectorExpression = SECKILL_ORDER_TAG,
    maxReconsumeTimes = 3
)
public class SeckillOrderConsumer implements RocketMQListener<SeckillOrderMessage> {
```

**Message handling pattern** (lines 33-43):
```java
@Override
public void onMessage(SeckillOrderMessage orderMsg) {
    log.info("收到秒杀订单消息: orderId={}, userId={}, voucherId={}",
        orderMsg.getOrderId(), orderMsg.getUserId(), orderMsg.getVoucherId());
    try {
        voucherOrderService.handleVoucherOrder(orderMsg.toVoucherOrder());
    } catch (Exception e) {
        log.error("订单消费失败，触发重试: orderId={}", orderMsg.getOrderId(), e);
        throw new RuntimeException(e);  // 抛异常触发 RocketMQ 重试
    }
}
```

**Note:** Consumer will call `handleVoucherOrder()` which now uses LockTemplate. Idempotency is handled at DB layer via unique index in `deductStockAndSave()`.

---

### `NoteFromVisit/src/main/resources/db/hmdp.sql` (migration, batch)

**Analog:** Self-modification - existing schema provides baseline

**Current tb_voucher_order table structure** (from hmdp.sql):
```sql
CREATE TABLE `tb_voucher_order`  (
  `id` bigint(20) NOT NULL COMMENT '主键',
  `user_id` bigint(20) UNSIGNED NOT NULL COMMENT '下单的用户id',
  `voucher_id` bigint(20) UNSIGNED NOT NULL COMMENT '购买的代金券id',
  `pay_type` tinyint(1) UNSIGNED NOT NULL DEFAULT 1 COMMENT '支付方式 1：余额支付；2：支付宝；3：微信',
  `status` tinyint(1) UNSIGNED NOT NULL DEFAULT 1 COMMENT '订单状态，1：未支付；2：已支付；3：已核销；4：已取消；5：退款中；6：已退款',
  `create_time` timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '下单时间',
  `pay_time` timestamp NULL DEFAULT NULL COMMENT '支付时间',
  `use_time` timestamp NULL DEFAULT NULL COMMENT '核销时间',
  `refund_time` timestamp NULL DEFAULT NULL COMMENT '退款时间',
  `update_time` timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (`id`) USING BTREE
) ENGINE = InnoDB CHARACTER SET = utf8mb4 COLLATE = utf8mb4_general_ci ROW_FORMAT = Compact;
```

**Expected DDL to add unique index (D-08):**
```sql
-- D-08: 添加联合唯一索引实现 DB 层幂等
ALTER TABLE `tb_voucher_order` 
ADD UNIQUE INDEX `uk_voucher_user` (`voucher_id`, `user_id`);
```

---

### `NoteFromVisit/src/test/java/com/sengang/utils/LockTemplateTest.java` (test, unit-test)

**Analog:** `NoteFromVisit/src/test/java/com/sengang/seckill/SeckillLuaTest.java`

**Test imports pattern** (from SeckillLuaTest.java lines 1-13):
```java
package com.sengang.seckill;

import org.junit.jupiter.api.*;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.core.io.ClassPathResource;

import java.util.Collections;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
```

**Test class structure pattern** (from SeckillLuaTest.java lines 21-31):
```java
/**
 * Unit test for seckill.lua script behavior verification.
 * Uses mock to verify script execution parameters.
 *
 * For integration tests with real Redis, run:
 *   mvn test -Dtest=LocalRedisIntegrationTest
 */
class SeckillLuaTest {

    private static DefaultRedisScript<Long> seckillScript;

    @BeforeAll
    static void loadScript() {
        // setup code
    }
```

**Test method pattern** (from SeckillLuaTest.java lines 33-36):
```java
@Test
void luaScriptShouldBeLoadable() {
    assertNotNull(seckillScript);
    assertNotNull(seckillScript.getScriptAsString());
}
```

---

### `NoteFromVisit/src/test/java/com/sengang/seckill/SeckillIdempotencyTest.java` (test, integration)

**Analog:** `NoteFromVisit/src/test/java/com/sengang/integration/LocalRedisIntegrationTest.java`

**Integration test imports pattern** (from LocalRedisIntegrationTest.java lines 1-15):
```java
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
```

**Setup pattern** (from LocalRedisIntegrationTest.java lines 24-33):
```java
private static StringRedisTemplate redisTemplate;
private static final String CACHE_SHOP_KEY = "cache:shop:";

@BeforeAll
static void setUp() {
    RedisStandaloneConfiguration config = new RedisStandaloneConfiguration("localhost", 6379);
    LettuceConnectionFactory factory = new LettuceConnectionFactory(config);
    factory.afterPropertiesSet();
    redisTemplate = new StringRedisTemplate(factory);
    
    // 清空测试数据
    redisTemplate.getConnectionFactory().getConnection().flushAll();
}
```

**Teardown pattern** (from LocalRedisIntegrationTest.java lines 97-103):
```java
@AfterAll
static void tearDown() {
    // 清理测试数据
    if (redisTemplate != null) {
        redisTemplate.getConnectionFactory().getConnection().flushAll();
    }
}
```

---

## Shared Patterns

### Redisson Client Configuration
**Source:** `NoteFromVisit/src/main/java/com/sengang/config/RedisConfig.java`
**Apply to:** LockTemplate initialization

```java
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
```

### Redis Key Constants
**Source:** `NoteFromVisit/src/main/java/com/sengang/utils/RedisConstants.java`
**Apply to:** LockTemplate key prefix, idempotency keys

```java
// === Lock constants ===
public static final String LOCK_SHOP_KEY = "lock:shop:";
public static final Long LOCK_SHOP_TTL = 10L;

// === Seckill constants ===
public static final String SECKILL_STOCK_KEY = "seckill:stock:";
public static final String SECKILL_PENDING_KEY_PREFIX = "seckill:order:";
public static final String SECKILL_ORDER_KEY_PREFIX = "seckill:order:";
public static final Long SECKILL_PENDING_TTL_MINUTES = 5L;

// === Cache rebuild lock constants (D-03) ===
public static final String LOCK_CACHE_REBUILD_KEY = "lock:cache:rebuild:";
public static final Long LOCK_CACHE_REBUILD_WAIT_TIME = 1L;
public static final Long LOCK_CACHE_REBUILD_LEASE_TIME = -1L;
```

### Lombok Annotations
**Source:** Multiple utility classes
**Apply to:** LockTemplate, test classes

```java
@Component
@Slf4j  // For logging
public class LockTemplate {
    // ...
}
```

### MQ Constants Pattern
**Source:** `NoteFromVisit/src/main/java/com/sengang/utils/MqConstants.java`
**Apply to:** Any new topic/tag constants

```java
package com.sengang.utils;

public interface MqConstants {
    // Topic and consumer group constants pattern
    String SECKILL_ORDER_TOPIC = "seckill-order";
    String SECKILL_ORDER_CONSUMER_GROUP = "seckill-order-consumer";
    String SECKILL_ORDER_TAG = "create";
}
```

---

## No Analog Found

Files with no close match in the codebase (planner should use RESEARCH.md patterns instead):

| File | Role | Data Flow | Reason |
|------|------|-----------|--------|
| None | — | — | All files have existing analogs or are modifications |

---

## Metadata

**Analog search scope:**
- `NoteFromVisit/src/main/java/com/sengang/utils/` — utility classes
- `NoteFromVisit/src/main/java/com/sengang/service/impl/` — service implementations
- `NoteFromVisit/src/main/java/com/sengang/listener/` — MQ listeners
- `NoteFromVisit/src/main/java/com/sengang/config/` — configuration classes
- `NoteFromVisit/src/test/java/` — test files
- `NoteFromVisit/src/main/resources/db/` — database schema

**Files scanned:** 18 source files, 10 test files
**Pattern extraction date:** 2026-04-20

---

## Key Patterns Summary

1. **Utility class pattern:** `@Component` + `@Resource` injection + `@Slf4j` logging (see `RedisIdWorker.java`, `CacheFacade.java`)
2. **Lock pattern:** `redissonClient.getLock()` + `tryLock()` + `finally { unlock() }` (see `VoucherOrderServiceImpl.java`)
3. **Self-injection for @Transactional AOP:** `@Resource @Lazy private VoucherOrderService self;` (see `VoucherOrderServiceImpl.java`)
4. **Consumer pattern:** `@RocketMQMessageListener` + `implements RocketMQListener<T>` (see `SeckillOrderConsumer.java`)
5. **Test pattern:** JUnit 5 `@BeforeAll`/`@AfterAll` + mock/static setup (see `SeckillLuaTest.java`, `LocalRedisIntegrationTest.java`)
6. **Constants pattern:** Interface with `public static final String` constants (see `RedisConstants.java`, `MqConstants.java`)
