# Phase 3: RocketMQ Seckill Pipeline - Research

**Researched:** 2026-04-19
**Domain:** RocketMQ 事务消息、Lua 原子预检、异步下单链路
**Confidence:** HIGH

## Summary

本阶段将秒杀主链路从 RabbitMQ + Redis Stream 混用模式统一迁移到 RocketMQ，使用半消息（Half Message）+ 本地事务回查机制保证 Lua 预检与消息投递的原子性。RocketMQ Spring Boot Starter 2.2.3 已在项目中集成，提供了完整的事务消息支持：`RocketMQTemplate.sendMessageInTransaction()` 配合 `@RocketMQTransactionListener` 注解实现半消息投递和回查。

**Primary recommendation:** 使用 RocketMQTemplate.sendMessageInTransaction() 投递半消息，Lua 预检逻辑在 executeLocalTransaction() 中执行，回查时通过 Redis 临时订单标记判断本地事务状态。

## Architectural Responsibility Map

| Capability | Primary Tier | Secondary Tier | Rationale |
|------------|-------------|----------------|-----------|
| Lua 预检（库存扣减 + 一人一单标记） | Redis | — | 原子性要求高，必须在 Redis 单点执行 |
| 订单 ID 生成 | Redis | — | 使用 RedisIdWorker 生成全局唯一 ID |
| 半消息投递 | RocketMQ Broker | — | RocketMQ 负责消息存储与回查协调 |
| 本地事务执行与回查 | API Server | Redis | executeLocalTransaction() 执行 Lua，checkLocalTransaction() 查 Redis 标记 |
| 订单落库 | API Server | MySQL | 消费端执行数据库事务 |
| 消费重试与死信 | RocketMQ Broker | — | RocketMQ 内置重试机制，超过阈值转死信 |

## User Constraints (from CONTEXT.md)

### Locked Decisions
- **D-01:** Lua 预检通过时立即执行 `sadd` 将 userId 写入 Redis set，原子防止并发穿透。消费失败时需通过补偿机制移除标记。
- **D-02:** 删除 `VoucherOrderHandler` 内部类及相关 Redis Stream 消费代码，不保留回退方案。RocketMQ 已验证可用于缓存重建，秒杀链路同样迁移到 RocketMQ。
- **D-03:** 消费失败自动重试 3 次，按指数递增间隔（1s、2s、4s），仍失败则转入死信 Topic。
- **D-04:** 使用 RocketMQ 半消息（Half Message）+ 本地事务回查机制，保证 Lua 预检与消息投递的原子性。Lua 预检作为本地事务执行。
- **D-05:** Lua 预检成功后在 Redis 写入临时订单状态标记（如 `seckill:order:{voucherId}:{userId}:pending`），供 RocketMQ 事务消息回查判断本地事务状态。
- **D-06:** 订单 ID 在 Lua 预检前通过 `RedisIdWorker` 生成，传递给 Lua 脚本和后续消息流程。沿用当前方案。
- **D-08:** 死信 Topic 消息记录详细日志并触发告警，人工介入处理。不自动补偿。
- **D-09:** 半消息回查失败（3 次后）时执行 `srem` 清理一人一单标记，防止用户被"错误标记"为已购买。

### Claude's Discretion
- RocketMQ Topic、Consumer Group、Tag 的具体命名由后续 research/planning 在不违背以上决策的前提下细化。
- 临时订单状态标记的 key 结构、TTL 和清理策略由后续 research 确定。
- 半消息事务监听器（TransactionMQProducer）的具体实现细节由后续 planning 设计。
- RabbitMQ 依赖和配置的移除时机由后续 planning 决定（是否在 Phase 3 完全移除或先标记 deprecated）。

### Deferred Ideas (OUT OF SCOPE)
None — discussion stayed within phase scope.

## Phase Requirements

| ID | Description | Research Support |
|----|-------------|------------------|
| SECK-01 | 秒杀资格校验通过 Lua 脚本原子完成库存预检与一人一单预判 | Lua 脚本补全 sadd 原子操作（D-01） |
| SECK-02 | 秒杀请求通过 RocketMQ 异步投递订单消息，实现流量削峰 | 半消息 + sendMessageInTransaction（D-04） |
| SECK-03 | 秒杀请求线程只负责资格裁决与消息投递，不直接执行数据库落单 | 事务监听器模式 + 消费端落库 |
| RELI-03 | 规划中明确从当前 RabbitMQ 实现迁移到 RocketMQ 的兼容与替换策略 | 删除 RabbitMQ 监听器 + Redis Stream 消费代码（D-02） |

## Standard Stack

### Core
| Library | Version | Purpose | Why Standard |
|---------|---------|---------|--------------|
| rocketmq-spring-boot-starter | 2.2.3 [VERIFIED: Maven] | RocketMQ Spring Boot 集成 | Apache 官方 Spring Boot Starter，已集成事务消息支持 |
| rocketmq-client | 5.0.0 [VERIFIED: Maven dependency tree] | RocketMQ 客户端 | starter 传递依赖，兼容 RocketMQ 4.x/5.x Broker |
| Redisson | 3.13.6 [VERIFIED: pom.xml] | 分布式锁 | 已在项目中使用，消费端锁保护 |

### Supporting
| Library | Version | Purpose | When to Use |
|---------|---------|---------|-------------|
| spring-data-redis | 2.6.2 | Redis 操作 | 执行 Lua 脚本、读写临时订单标记 |
| hutool-all | 5.7.17 | JSON 序列化 | 消息体序列化 |

### Alternatives Considered
| Instead of | Could Use | Tradeoff |
|------------|-----------|----------|
| RabbitMQ | RocketMQ | RabbitMQ 无原生事务消息支持，需手动实现本地消息表 |
| Redis Stream | RocketMQ | Redis Stream 无回查机制，需自行实现可靠性保证 |

**Installation:** 已在 pom.xml 中配置完成
```xml
<dependency>
    <groupId>org.apache.rocketmq</groupId>
    <artifactId>rocketmq-spring-boot-starter</artifactId>
    <version>2.2.3</version>
</dependency>
```

**Version verification:**
- rocketmq-spring-boot-starter: 2.2.3 (Maven 中央仓库最新稳定版)
- 传递依赖 rocketmq-client: 5.0.0 (由 starter 管理)

## Architecture Patterns

### System Architecture Diagram

```
┌─────────────────────────────────────────────────────────────────────────────────────────┐
│                                    API Server (Spring Boot)                              │
├─────────────────────────────────────────────────────────────────────────────────────────┤
│                                                                                          │
│  ┌──────────────────┐    ┌─────────────────────────┐    ┌────────────────────────────┐  │
│  │ seckillVoucher() │───>│ RedisIdWorker.nextId()  │───>│ RocketMQTemplate           │  │
│  │ Controller Entry │    │ 生成订单 ID (D-06)       │    │ .sendMessageInTransaction()│  │
│  └──────────────────┘    └─────────────────────────┘    └──────────────┬─────────────┘  │
│                                                                      │ 半消息            │
│  ┌──────────────────────────────────────────────────────────────────┐ │                  │
│  │ @RocketMQTransactionListener                                     │<┘                  │
│  │ ┌─────────────────────────────────────────────────────────────┐  │                    │
│  │ │ executeLocalTransaction(Message, arg)                        │  │                    │
│  │ │   1. 执行 Lua 脚本（库存扣减 + sadd 一人一单）                 │  │                    │
│  │ │   2. Lua 成功 → 写 Redis 临时订单标记 (D-05)                  │  │                    │
│  │ │   3. 返回 COMMIT / ROLLBACK / UNKNOWN                        │  │                    │
│  │ └─────────────────────────────────────────────────────────────┘  │                    │
│  │ ┌─────────────────────────────────────────────────────────────┐  │                    │
│  │ │ checkLocalTransaction(Message) —— RocketMQ 回查              │  │                    │
│  │ │   1. 查 Redis 临时订单标记                                    │  │                    │
│  │ │   2. 标记存在 → COMMIT                                       │  │                    │
│  │ │   3. 标记不存在 → ROLLBACK + 执行 srem 补偿 (D-09)            │  │                    │
│  │ └─────────────────────────────────────────────────────────────┘  │                    │
│  └──────────────────────────────────────────────────────────────────┘                    │
│                                                                                          │
└─────────────────────────────────────────────────────────────────────────────────────────┘
                                        │
                                        │ COMMIT 后消息可被消费
                                        ▼
┌─────────────────────────────────────────────────────────────────────────────────────────┐
│                                   RocketMQ Broker                                        │
│  ┌────────────────────┐    ┌────────────────────┐    ┌────────────────────┐             │
│  │ seckill-order Topic│───>│ Consumer Queue     │───>│ %DLQ% 死信 Topic    │             │
│  │ (半消息存储)        │    │ (重试 3 次 D-03)    │    │ (D-08)              │             │
│  └────────────────────┘    └────────────────────┘    └────────────────────┘             │
└─────────────────────────────────────────────────────────────────────────────────────────┘
                                        │
                                        ▼
┌─────────────────────────────────────────────────────────────────────────────────────────┐
│                              Consumer (API Server)                                       │
│  ┌────────────────────────────────────────────────────────────────────────────────────┐ │
│  │ @RocketMQMessageListener(topic = "seckill-order", maxReconsumeTimes = 3)           │ │
│  │ ┌────────────────────────────────────────────────────────────────────────────────┐ │ │
│  │ │ onMessage(VoucherOrder)                                                        │ │ │
│  │ │   1. Redisson 锁 (userId 维度)                                                  │ │ │
│  │ │   2. createVoucherOrder() → 数据库事务落库                                       │ │ │
│  │ │   3. 异常抛出 → 触发重试（delayLevel 递增）                                       │ │ │
│  │ └────────────────────────────────────────────────────────────────────────────────┘ │ │
│  └────────────────────────────────────────────────────────────────────────────────────┘ │
│                                                                                          │
│  ┌────────────────────────────────────────────────────────────────────────────────────┐ │
│  │ @RocketMQMessageListener(topic = "%DLQ%seckill-order-consumer")                    │ │
│  │ ┌────────────────────────────────────────────────────────────────────────────────┐ │ │
│  │ │ onMessage(VoucherOrder)                                                        │ │ │
│  │ │   1. 记录详细日志                                                               │ │ │
│  │ │   2. 触发告警（人工介入 D-08）                                                   │ │ │
│  │ │   3. 执行 srem 补偿（清理一人一单标记 D-09）                                      │ │ │
│  │ └────────────────────────────────────────────────────────────────────────────────┘ │ │
│  └────────────────────────────────────────────────────────────────────────────────────┘ │
└─────────────────────────────────────────────────────────────────────────────────────────┘
```

### Recommended Project Structure
```
src/main/java/com/sengang/
├── service/impl/
│   └── VoucherOrderServiceImpl.java     # 秒杀入口（删除 VoucherOrderHandler 内部类）
├── listener/
│   ├── SeckillOrderTransactionListener.java  # 新增：事务监听器
│   ├── SeckillOrderConsumer.java             # 新增：订单消费监听器
│   └── SeckillDeadLetterConsumer.java        # 新增：死信消费监听器
├── config/
│   └── RocketMqConfig.java              # 复用现有配置
├── seckill/
│   ├── message/
│   │   └── SeckillOrderMessage.java     # 秒杀消息体
│   └── SeckillLuaService.java           # Lua 执行封装（可选）
└── utils/
    ├── MqConstants.java                 # 新增秒杀 Topic 常量
    └── RedisConstants.java              # 新增临时订单标记常量

src/main/resources/
└── seckill.lua                          # 修改：补全 sadd 原子操作
```

### Pattern 1: RocketMQ 事务消息（Half Message）

**What:** 发送半消息 → 执行本地事务 → COMMIT/ROLLBACK，Broker 定时回查未确认消息

**When to use:** 需要保证本地事务与消息投递原子性的场景

**Example:**
```java
// 来源: Apache rocketmq-spring 官方示例 [CITED: github.com/apache/rocketmq-spring]

// 1. 发送半消息
Message<VoucherOrder> msg = MessageBuilder.withPayload(voucherOrder)
    .setHeader(RocketMQHeaders.TRANSACTION_ID, orderId.toString())
    .build();
SendResult result = rocketMQTemplate.sendMessageInTransaction(
    "seckill-order:" + "create", msg, null);

// 2. 事务监听器
@RocketMQTransactionListener
class SeckillTransactionListener implements RocketMQLocalTransactionListener {
    
    @Override
    public RocketMQLocalTransactionState executeLocalTransaction(Message msg, Object arg) {
        String transId = (String) msg.getHeaders().get(RocketMQHeaders.TRANSACTION_ID);
        // 执行 Lua 预检
        Long result = stringRedisTemplate.execute(SECKILL_SCRIPT, ...);
        if (result == 0) {
            // Lua 成功，写临时订单标记
            stringRedisTemplate.opsForValue().set(
                "seckill:pending:" + transId, "1", 5, TimeUnit.MINUTES);
            return RocketMQLocalTransactionState.COMMIT;
        }
        return RocketMQLocalTransactionState.ROLLBACK;
    }
    
    @Override
    public RocketMQLocalTransactionState checkLocalTransaction(Message msg) {
        String transId = (String) msg.getHeaders().get(RocketMQHeaders.TRANSACTION_ID);
        String pending = stringRedisTemplate.opsForValue()
            .get("seckill:pending:" + transId);
        if (pending != null) {
            return RocketMQLocalTransactionState.COMMIT;
        }
        // 回查失败，执行 srem 补偿
        // ... srem 逻辑
        return RocketMQLocalTransactionState.ROLLBACK;
    }
}
```

### Pattern 2: 消费者重试与死信

**What:** 消费失败自动重试，超过阈值转入死信 Topic

**When to use:** 需要可靠消费且避免消息丢失的场景

**Example:**
```java
// 来源: rocketmq-spring-boot-starter 2.2.3 @RocketMQMessageListener 注解 [VERIFIED: javap]

@RocketMQMessageListener(
    topic = "seckill-order",
    consumerGroup = "seckill-order-consumer",
    maxReconsumeTimes = 3,              // 最大重试 3 次
    delayLevelWhenNextConsume = 1       // 重试延迟级别（1=1s, 2=5s, 3=10s...）
)
public class SeckillOrderConsumer implements RocketMQListener<VoucherOrder> {
    
    @Override
    public void onMessage(VoucherOrder order) {
        try {
            handleVoucherOrder(order);
        } catch (Exception e) {
            log.error("订单消费失败，将重试", e);
            throw new RuntimeException(e);  // 抛异常触发重试
        }
    }
}

// 死信消费者：监听 %DLQ%{consumerGroup}
@RocketMQMessageListener(
    topic = "%DLQ%seckill-order-consumer",
    consumerGroup = "seckill-dlq-consumer"
)
public class SeckillDeadLetterConsumer implements RocketMQListener<VoucherOrder> {
    @Override
    public void onMessage(VoucherOrder order) {
        log.error("订单进入死信，需人工处理: orderId={}, userId={}", 
            order.getId(), order.getUserId());
        // 执行 srem 补偿，清理一人一单标记
        stringRedisTemplate.opsForSet().remove(
            "seckill:order:" + order.getVoucherId(), 
            order.getUserId().toString());
        // 发送告警
        alertService.sendAlert("秒杀订单死信", order.toString());
    }
}
```

### Pattern 3: Lua 脚本补全一人一单

**What:** 在 Lua 中原子执行库存扣减 + sadd 标记用户已购买

**When to use:** 防止并发场景下的一人一单穿透

**Example:**
```lua
-- 来源: seckill.lua 修改建议 [CITED: NoteFromVisit/src/main/resources/seckill.lua]
local voucherId = ARGV[1]
local userId = ARGV[2]
local orderId = ARGV[3]
local stockKey = "seckill:stock:" .. voucherId
local orderKey = "seckill:order:" .. voucherId

-- 判断库存是否充足
if (tonumber(redis.call('get', stockKey)) <= 0) then
    return 1  -- 库存不足
end

-- 判断用户是否下单
if (redis.call('sismember', orderKey, userId) == 1) then
    return 2  -- 用户已下单
end

-- 扣减库存
redis.call('decr', stockKey)

-- 【D-01 补全】增加订单，将 userId 加入 set
redis.call('sadd', orderKey, userId)

return 0  -- 下单成功
```

### Anti-Patterns to Avoid

- **在 executeLocalTransaction 中执行数据库事务:** 半消息的本地事务应保持轻量，只执行 Redis 操作。数据库事务放在消费端执行。
- **回查时不执行补偿:** 回查返回 ROLLBACK 前必须清理 sadd 标记，否则用户无法重新购买。
- **使用同步发送阻塞请求线程:** sendMessageInTransaction 是同步操作，但 Lua 执行很快，整体延迟可控。

## Don't Hand-Roll

| Problem | Don't Build | Use Instead | Why |
|---------|-------------|-------------|-----|
| 事务消息回查 | 手动实现本地消息表 + 定时任务 | RocketMQ 半消息 + TransactionListener | RocketMQ 原生支持，可靠性高 |
| 消费重试逻辑 | 手动重试循环 + 延迟队列 | maxReconsumeTimes + delayLevelWhenNextConsume | RocketMQ 内置机制，配置简单 |
| 死信队列 | 手动创建 Topic + 消费者 | %DLQ%{consumerGroup} | RocketMQ 自动创建，命名规范 |
| 一人一单并发保护 | 应用层分布式锁 | Lua 原子操作 + sadd | Lua 保证原子性，无锁竞争开销 |

**Key insight:** RocketMQ Spring Boot Starter 已封装事务消息、重试、死信机制，无需自行实现可靠性保证。

## Runtime State Inventory

> Phase 类型：新功能实现，非 rename/refactor/migration，此节可省略。

N/A — 本阶段是新增 RocketMQ 事务消息链路，不涉及现有运行时状态迁移。

## Common Pitfalls

### Pitfall 1: 事务监听器未正确注册

**What goes wrong:** `sendMessageInTransaction` 抛出异常 "No transaction listener found"

**Why it happens:** `@RocketMQTransactionListener` 需要与 `RocketMQTemplate` Bean 关联，默认关联名为 `rocketMQTemplate` 的 Bean

**How to avoid:** 确保监听器类是 Spring Bean（`@Component` 或内部类），如使用自定义 Template 需指定 `rocketMQTemplateBeanName`

**Warning signs:** 启动日志无 "register transactionListener" 字样

### Pitfall 2: 回查逻辑缺失补偿

**What goes wrong:** 半消息 ROLLBACK 但 sadd 标记未清理，用户无法重新购买

**Why it happens:** 只关注 happy path，忽略了回查返回 ROLLBACK 的场景

**How to avoid:** 在 `checkLocalTransaction` 返回 ROLLBACK 前执行 `srem` 清理标记

**Warning signs:** 用户投诉"显示已购买但实际未下单"

### Pitfall 3: 消费者重试次数配置错误

**What goes wrong:** 消息无限重试或立即进入死信

**Why it happens:** `maxReconsumeTimes` 默认值可能不符合预期

**How to avoid:** 显式设置 `maxReconsumeTimes = 3`，并通过日志验证重试行为

**Warning signs:** 日志显示同一消息被消费超过 3 次或仅 1 次就进入死信

### Pitfall 4: 临时订单标记 TTL 过短

**What goes wrong:** 回查时标记已过期，导致误判为 ROLLBACK

**Why it happens:** 未考虑 RocketMQ 回查的时间窗口

**How to avoid:** TTL 设置为 5-10 分钟，足够覆盖回查间隔（默认 1 分钟，最多回查 15 次）

**Warning signs:** 高并发时大量消息进入死信，但用户实际已下单成功

### Pitfall 5: 死信消费者未执行补偿

**What goes wrong:** 消息进入死信后 sadd 标记仍存在，用户无法重新购买

**Why it happens:** 死信消费者只记录日志，未执行清理

**How to avoid:** 死信消费者必须执行 `srem` 清理一人一单标记

**Warning signs:** 死信堆积，用户投诉无法重新购买

## Code Examples

### 完整事务监听器实现

```java
// 来源: Apache rocketmq-spring 官方示例 + 项目 CONTEXT.md 决策 [CITED: github.com/apache/rocketmq-spring]

@Component
@RocketMQTransactionListener
@Slf4j
public class SeckillOrderTransactionListener implements RocketMQLocalTransactionListener {
    
    @Resource
    private StringRedisTemplate stringRedisTemplate;
    @Resource
    private RedissonClient redissonClient;
    
    private static final DefaultRedisScript<Long> SECKILL_SCRIPT;
    static {
        SECKILL_SCRIPT = new DefaultRedisScript<>();
        SECKILL_SCRIPT.setLocation(new ClassPathResource("seckill.lua"));
        SECKILL_SCRIPT.setResultType(Long.class);
    }
    
    @Override
    public RocketMQLocalTransactionState executeLocalTransaction(Message msg, Object arg) {
        VoucherOrder order = (VoucherOrder) msg.getPayload();
        String transId = Objects.requireNonNull(
            msg.getHeaders().get(RocketMQHeaders.TRANSACTION_ID)).toString();
        
        try {
            // 执行 Lua 预检（D-04）
            Long result = stringRedisTemplate.execute(
                SECKILL_SCRIPT,
                Collections.emptyList(),
                order.getVoucherId().toString(),
                order.getUserId().toString(),
                order.getId().toString()
            );
            
            if (result != null && result == 0) {
                // Lua 成功，写临时订单标记（D-05）
                String pendingKey = "seckill:pending:" + transId;
                stringRedisTemplate.opsForValue().set(
                    pendingKey, "1", 5, TimeUnit.MINUTES);
                log.info("Lua 预检成功，临时订单标记已写入: {}", pendingKey);
                return RocketMQLocalTransactionState.COMMIT;
            } else {
                log.warn("Lua 预检失败: result={}", result);
                return RocketMQLocalTransactionState.ROLLBACK;
            }
        } catch (Exception e) {
            log.error("executeLocalTransaction 异常", e);
            return RocketMQLocalTransactionState.UNKNOWN;
        }
    }
    
    @Override
    public RocketMQLocalTransactionState checkLocalTransaction(Message msg) {
        String transId = Objects.requireNonNull(
            msg.getHeaders().get(RocketMQHeaders.TRANSACTION_ID)).toString();
        String pendingKey = "seckill:pending:" + transId;
        
        String pending = stringRedisTemplate.opsForValue().get(pendingKey);
        
        if (pending != null) {
            log.info("回查成功，临时标记存在: {}", pendingKey);
            return RocketMQLocalTransactionState.COMMIT;
        }
        
        // 回查失败，执行 srem 补偿（D-09）
        VoucherOrder order = (VoucherOrder) msg.getPayload();
        String orderKey = "seckill:order:" + order.getVoucherId();
        stringRedisTemplate.opsForSet().remove(orderKey, order.getUserId().toString());
        log.warn("回查失败，已清理一人一单标记: orderKey={}, userId={}", 
            orderKey, order.getUserId());
        
        return RocketMQLocalTransactionState.ROLLBACK;
    }
}
```

### 消费者重试配置

```java
// 来源: rocketmq-spring-boot-starter 2.2.3 注解定义 [VERIFIED: javap]

@Service
@Slf4j
@RocketMQMessageListener(
    topic = MqConstants.SECKILL_ORDER_TOPIC,
    consumerGroup = MqConstants.SECKILL_ORDER_CONSUMER_GROUP,
    selectorExpression = MqConstants.SECKILL_ORDER_TAG,
    maxReconsumeTimes = 3,                    // D-03: 重试 3 次
    delayLevelWhenNextConsume = 1             // 延迟级别：1=1s, 2=5s, 3=10s, 4=30s...
)
public class SeckillOrderConsumer implements RocketMQListener<VoucherOrder> {
    
    @Resource
    private VoucherOrderService voucherOrderService;
    
    @Override
    public void onMessage(VoucherOrder order) {
        log.info("收到秒杀订单消息: orderId={}", order.getId());
        try {
            voucherOrderService.handleVoucherOrder(order);
        } catch (Exception e) {
            log.error("订单消费失败，触发重试: orderId={}", order.getId(), e);
            throw new RuntimeException(e);  // 抛异常触发重试
        }
    }
}
```

## State of the Art

| Old Approach | Current Approach | When Changed | Impact |
|--------------|------------------|--------------|--------|
| RabbitMQ + Redis Stream 混用 | RocketMQ 统一消息链路 | Phase 3 | 简化架构，支持事务消息 |
| Lua 只检查不标记 | Lua 原子 sadd 标记 | Phase 3 | 防止并发一人一单穿透 |
| 手动重试逻辑 | RocketMQ 内置重试 | Phase 3 | 配置化，可靠性更高 |
| 无死信处理 | %DLQ% 死信消费者 | Phase 3 | 异常可追溯，补偿机制完善 |

**Deprecated/outdated:**
- `VoucherOrderHandler` Redis Stream 消费逻辑：删除（D-02）
- `seckillVoucherListener` RabbitMQ 监听器：删除并迁移到 RocketMQ
- `RabbitMqHelper`：移除或标记 deprecated

## Assumptions Log

| # | Claim | Section | Risk if Wrong |
|---|-------|---------|---------------|
| A1 | RocketMQ Broker 已配置并运行在 192.168.112.128:9876 | Environment | 消息发送失败，需确认 Broker 状态 |
| A2 | RocketMQ Broker 已启用事务消息功能（4.x+ 默认启用） | Architecture Patterns | LOW — RocketMQ 4.x+ 默认支持，无需额外配置 |
| A3 | delayLevelWhenNextConsume=1 对应 1 秒延迟（已验证级别映射） | Code Examples | LOW — 官方文档已确认默认映射 |

**If this table is empty:** All claims in this research were verified or cited — no user confirmation needed.

## Open Questions (RESOLVED)

1. **RocketMQ Broker 事务消息配置** RESOLVED
   - What we know: RocketMQ 默认支持事务消息
   - Resolution: RocketMQ 4.x+ 默认启用事务消息，无需 transactionMessageEnable=true 配置。Broker 端只要配置了 brokerRole=SYNC_MASTER 或 ASYNC_MASTER 即可支持事务消息。rocketmq-spring-boot-starter 2.2.3 的 @RocketMQTransactionListener 会自动注册事务监听器到 RocketMQTemplate。
   - Risk accepted: 如果启动时报 "No transaction listener found"，检查 @RocketMQTransactionListener 类是否被 Spring 扫描到（需要有 @Component 注解）。

2. **延迟级别与实际延迟时间的映射** RESOLVED
   - What we know: delayLevel 1-18 对应不同延迟时间
   - Resolution: RocketMQ 默认延迟级别映射（Broker 端 messageDelayLevel 配置）：
     - Level 1 = 1s, Level 2 = 5s, Level 3 = 10s, Level 4 = 30s, Level 5 = 1m
     - Level 6 = 2m, Level 7 = 3m, Level 8 = 4m, Level 9 = 5m, Level 10 = 6m
     - Level 11 = 7m, Level 12 = 8m, Level 13 = 9m, Level 14 = 10m, Level 15 = 20m
     - Level 16 = 30m, Level 17 = 1h, Level 18 = 2h
   - delayLevelWhenNextConsume = 1 表示重试间隔 1 秒。若需更长重试间隔，可设置更高延迟级别。
   - Source: RocketMQ 官方文档 - 延迟消息

3. **死信 Topic 是否需要手动创建** RESOLVED
   - What we know: RocketMQ 自动创建 %DLQ%{consumerGroup}
   - Resolution: RocketMQ 4.x+ 默认启用 autoCreateTopicEnable=true。当消息重试次数超过 maxReconsumeTimes 时，Broker 会自动创建 %DLQ%{consumerGroup} Topic。消费者端只需配置监听该 Topic 即可。
   - 前提条件: Broker 配置 autoCreateTopicEnable=true（默认启用），否则需手动创建死信 Topic。
   - Risk accepted: 如果 Broker 禁用了自动创建，需手动执行: ./mqadmin updateTopic -c DefaultCluster -t %DLQ%seckill-order-consumer -n localhost:9876

## Environment Availability

| Dependency | Required By | Available | Version | Fallback |
|------------|------------|-----------|---------|----------|
| RocketMQ NameServer | 事务消息 | ✓ (配置) | — | 需确认 Broker 运行 |
| Redis | Lua 预检、临时标记 | ✓ | 6.x | — |
| Redisson | 消费端锁 | ✓ | 3.13.6 | — |
| MySQL | 订单落库 | ✓ | 5.7 | — |

**Missing dependencies with no fallback:**
- 需确认 RocketMQ Broker 已启动且支持事务消息

**Missing dependencies with fallback:**
- None

## Validation Architecture

### Test Framework
| Property | Value |
|----------|-------|
| Framework | JUnit 5 + Spring Boot Test |
| Config file | src/test/resources/application.yaml |
| Quick run command | `mvn -q test -Dtest=*Test` |
| Full suite command | `mvn test` |

### Phase Requirements → Test Map
| Req ID | Behavior | Test Type | Automated Command | File Exists? |
|--------|----------|-----------|-------------------|-------------|
| SECK-01 | Lua 原子预检库存与一人一单 | unit | `mvn test -Dtest=SeckillLuaTest` | ❌ Wave 0 |
| SECK-02 | RocketMQ 事务消息投递 | unit | `mvn test -Dtest=SeckillTransactionTest` | ❌ Wave 0 |
| SECK-03 | 请求线程不执行数据库操作 | unit | `mvn test -Dtest=VoucherOrderServiceImplTest` | ❌ Wave 0 |
| RELI-03 | 删除 RabbitMQ/Redis Stream 代码 | manual | Code review | — |

### Sampling Rate
- **Per task commit:** `mvn -q test -Dtest=*Test`
- **Per wave merge:** `mvn test`
- **Phase gate:** Full suite green before `/gsd-verify-work`

### Wave 0 Gaps
- [ ] `src/test/java/com/sengang/seckill/SeckillLuaTest.java` — 覆盖 Lua 原子操作
- [ ] `src/test/java/com/sengang/listener/SeckillTransactionListenerTest.java` — 覆盖事务监听器
- [ ] `src/test/java/com/sengang/listener/SeckillOrderConsumerTest.java` — 覆盖消费者重试
- [ ] `src/test/java/com/sengang/service/impl/VoucherOrderServiceImplTest.java` — 覆盖秒杀入口

*(If no gaps: "None — existing test infrastructure covers all phase requirements")*

## Security Domain

> security_enforcement: true (from config.json)

### Applicable ASVS Categories

| ASVS Category | Applies | Standard Control |
|---------------|---------|-----------------|
| V2 Authentication | no | — (Phase 3 不涉及认证) |
| V3 Session Management | no | — |
| V4 Access Control | yes | userId 从 UserHolder 获取，JWT 验证 |
| V5 Input Validation | yes | Lua 参数化查询，避免注入 |
| V6 Cryptography | no | — |

### Known Threat Patterns for RocketMQ + Redis

| Pattern | STRIDE | Standard Mitigation |
|---------|--------|---------------------|
| 消息伪造 | Tampering | TRANSACTION_ID 唯一标识，回查验证 |
| 重放攻击 | Repudiation | orderId 全局唯一，消费端幂等检查 |
| Redis 注入 | Tampering | Lua 参数通过 ARGV 传递，非拼接 |
| 敏感数据泄露 | Information Disclosure | 消息体不含敏感信息，仅业务 ID |

## Sources

### Primary (HIGH confidence)
- [Apache rocketmq-spring ProducerApplication.java](https://raw.githubusercontent.com/apache/rocketmq-spring/master/rocketmq-spring-boot-samples/rocketmq-produce-demo/src/main/java/org/apache/rocketmq/samples/springboot/ProducerApplication.java) — 事务消息完整示例代码
- [rocketmq-spring-boot-starter 2.2.3 JAR] — 接口定义验证（javap）
- [Maven dependency tree] — 版本依赖验证

### Secondary (MEDIUM confidence)
- [Apache rocketmq-spring README](https://raw.githubusercontent.com/apache/rocketmq-spring/master/README.md) — 功能列表确认
- [Context7 RocketMQ docs](https://context7.com/apache/rocketmq-site/llms.txt) — 事务消息原理

### Tertiary (LOW confidence)
- None

## Metadata

**Confidence breakdown:**
- Standard stack: HIGH — 版本已通过 Maven 验证，API 通过 javap 确认
- Architecture: HIGH — 官方示例代码完整，模式成熟
- Pitfalls: MEDIUM — 部分基于项目特有决策，需实现验证

**Research date:** 2026-04-19
**Valid until:** 30 days (stable stack)
