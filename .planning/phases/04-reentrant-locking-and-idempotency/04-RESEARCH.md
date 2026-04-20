# Phase 4: Reentrant Locking and Idempotency - Research

**Researched:** 2026-04-20
**Domain:** Redisson 分布 Reentrant Lock + RocketMQ Idempotency + DB Unique Index
**Confidence:** HIGH

## Summary

Phase 4 聚焦 Redisson 可重入锁深化与幂等保护层补齐。当前 `VoucherOrderServiceImpl.handleVoucherOrder()` 已使用 Redisson 锁但未启用 Watchdog，`createVoucherOrder()` 方法未拆分导致无法验证可重入特性。RocketMQ 消费端（`SeckillOrderConsumer`）依赖 Lua 脚本的一人一单 sadd 标记，但缺少 DB 层幂等保护。

根据 CONTEXT.md 锁定决策：需实现 `LockTemplate` 工具类封装锁获取/释放模式，拆分 `createVoucherOrder()` 为 `checkOneOrder()` + `deductStockAndSave()` 形成可重入调用链，使用 `tryLock(0, -1, TimeUnit.SECONDS)` 启用 Watchdog 续期，并为 `tb_voucher_order` 表添加 `(voucher_id, user_id)` 联合唯一索引实现 DB 层幂等。

现有测试基线（`SeckillLuaTest`）覆盖 Lua 脚本验证，嵌入式 Redis 测试已在 Phase 3 落地（`LocalRedisIntegrationTest`），Phase 4 需新增锁模板测试和幂等保护测试。

**Primary recommendation:** 使用 Redisson 3.13.6 的 `tryLock(0, -1, TimeUnit.SECONDS)` 启用 Watchdog，抽取 `LockTemplate` 统一入口，拆分方法验证可重入，添加 DB 联合唯一索引补齐幂等层。

<user_constraints>
## User Constraints (from CONTEXT.md)

### Locked Decisions

#### 可重入锁的调用结构
- **D-01:** 方法拆分层次 — 将 `createVoucherOrder()` 拆分为 `checkOneOrder()` + `deductStockAndSave()`。
- **D-02:** `handleVoucherOrder()` 和 `checkOneOrder()` 都需要获取 userId 锁，形成可重入调用链。
- **D-03:** Redisson 锁本身支持同一线程可重入，拆分后的方法调用将验证此特性。

#### Watchdog 续期与租期策略
- **D-04:** 使用 `tryLock(0, -1, TimeUnit.SECONDS)` 启用 Watchdog 自动续期（默认 30s 续一次）。
- **D-05:** finally 块中无条件释放锁，正常返回和异常都确保解锁。
- **D-06:** Watchdog 续期时需确保 finally 不在事务提交前执行，避免竞态。

#### MQ 消费幂等保护层
- **D-07:** Redis + DB 双层幂等 — 消费端先查 Redis 标记（Lua sadd 已写入）或 DB 唯一索引，重复消息直接跳过。
- **D-08:** DB 层幂等使用 `(voucher_id, user_id)` 联合唯一索引，catch `DuplicateKeyException` 跳过。
- **D-09:** 重复消息、消息重试和补偿链路都通过幂等保护避免重复订单或超卖。

#### 锁模板与统一入口
- **D-10:** 抽取 `LockTemplate` 工具类，封装 getLock + tryLock + finally finally unlock 模式。
- **D-11:** 业务代码只调用 `lockTemplate.executeWithLock(lockKey, task)`，新入口无法绕过并发保护。

### Claude's Discretion
- `LockTemplate` 的具体实现细节、锁粒度扩展点和 Watchdog 续期间隔由后续 research/planning 在不违背以上决策的前提下细化。
- DB 联合唯一索引的创建时机和 DDL 语句由后续 planning 设计。
- Lua 脚本中一人一单 sadd 标记与幂等层的关系（是否冗余）由后续研究评估。

### Deferred Ideas (OUT OF SCOPE)
None — discussion stayed within phase scope.

</user_constraints>

<phase_requirements>
## Phase Requirements

| ID | Description | Research Support |
|----|-------------|------------------|
| SECK-04 | 订单消费者具备幂等处理能力，能够应对重复消息、重试和异常恢复 | Redis sadd 标记 + DB 联合唯一索引 + DuplicateKeyException 捕获 |
| LOCK-01 | 秒杀订单核心写路径使用 Redisson 分布式锁按 userId 维度互斥 | Redisson 3.13.6 已集成，LockTemplate 封装统一入口 |
| LOCK-02 | 业务逻辑中要真实出现同线程重复进入同一把锁的场景，并依赖可重入特性保证安全 | 拆分 `createVoucherOrder()` 形成可重入调用链 |
| LOCK-03 | 锁获取封装为统一入口，避免未来新增入口绕过并发保护 | LockTemplate.executeWithLock() 作为唯一入口 |
| LOCK-04 | 长事务或慢消费场景依赖 Redisson Watchdog 自动续期，避免锁提前释放 | tryLock(0, -1, TimeUnit.SECONDS) 启用 Watchdog |
| LOCK-05 | 锁与数据库事务共同保证集群场景下不超卖、不重复下单 | Lua 预检 + Redisson 锁 + DB 事务 + 联合唯一索引 |
</phase_requirements>

## Architectural Responsibility Map

| Capability | Primary Tier | Secondary Tier | Rationale |
|------------|-------------|----------------|-----------|
| 分布式锁获取与释放 | API / Backend (Redis) | — | Redisson 在 Redis 层实现分布式锁 |
| 可重入锁验证 | API / Backend | — | 业务方法拆分验证同一线程可重入 |
| Watchdog 自动续期 | API / Backend (Redisson 客户端) | — | Redisson 客户端后台线程维护 |
| DB 层幂等 | Database / Storage | — | MySQL 联合唯一索引 |
| MQ 消费幂等 | API / Backend | — | Redis 标记 + DB 唯一索引双重校验 |
| 事务边界管理 | API / Backend | — | Spring @Transactional 管理事务 |

## Standard Stack

### Core
| Library | Version | Purpose | Why Standard |
|---------|---------|---------|--------------|
| Redisson | 3.13.6 | 分布式可重入锁 + Watchdog | 已在 pom.xml，支持 tryLock(-1) 启用 Watchdog |
| MyBatis-Plus | 3.4.3 | ORM + DuplicateKeyException 处理 | 已在 pom.xml，支持联合唯一索引 |
| RocketMQ Spring Starter | 2.2.3 | MQ 消息传递 + 重试机制 | Phase 3 已引入 |
| Spring Data Redis | 2.6.2 | Redis 客户端 | 已在 pom.xml |

### Supporting
| Library | Version | Purpose | When to Use |
|---------|---------|---------|-------------|
| Lombok | 1.18.34 | 样板代码简化 | LockTemplate 类定义 |
| Hutool | 5.7.17 | JSON 序列化 | 测试中消息序列化 |

### Alternatives Considered
| Instead of | Could Use | Tradeoff |
|------------|-----------|----------|
| Redisson | 自定义 Redis SETNX 锁 | Redisson 提供 Watchdog 自动续期，自建需手动管理 TTL |
| DB 联合唯一索引 | 仅 Redis SETNX 幂等 | DB 索引提供更强持久化保证，Redis 可能丢失 |

**Version verification:**
```
Redisson: 3.13.6 [VERIFIED: pom.xml line 51]
MyBatis-Plus: 3.4.3 [VERIFIED: pom.xml line 96]
RocketMQ: 2.2.3 [VERIFIED: pom.xml line 119]
Spring Boot: 2.3.12.RELEASE [VERIFIED: pom.xml line 8]
```

## Architecture Patterns

### System Architecture Diagram

```
┌─────────────────────────────────────────────────────────────────────┐
│                        秒杀订单消费链路                              │
├─────────────────────────────────────────────────────────────────────┤
│                                                                     │
│  SeckillOrderConsumer.onMessage(SeckillOrderMessage)                │
│         │                                                           │
│         ▼                                                           │
│  ┌──────────────────────────────────────────────────────────────┐   │
│  │ VoucherOrderServiceImpl.handleVoucherOrder(order)             │   │
│  │        │                                                      │   │
│  │        ▼ (LockTemplate.executeWithLock)                       │   │
│  │  ┌────────────────────────────────────────────────────────┐   │   │
│  │  │ LockTemplate.executeWithLock(lockKey, task -> {       │   │   │
│  │  │     // 1. 获取 Redisson 锁 (tryLock(0, -1, SECONDS)) │   │   │
│  │  │     //    waitTime=0, leaseTime=-1 → 启用 Watchdog  │   │   │
│  │  │     // 2. finally 中解锁                                │   │   │
│  │  │                                                      │   │   │
│  │  │     @Transactional                                    │   │   │
│  │  │     self.checkOneOrder(order) {  // ← 可重入调用        │   │   │
│  │  │         // 3. 幂等校验：Redis sadd 标记              │   │   │
│  │  │         // 4. 调用 deductStockAndSave()               │   │   │
│  │  │     }                                                 │   │   │
│  │  │ })                                                   │   │   │
│  │  └────────────────────────────────────────────────────────┘   │   │
│  └──────────────────────────────────────────────────────────────┘   │
│         │                                                           │
│         ▼                                                           │
│  ┌──────────────────────────────────────────────────────────────┐   │
│  │ VoucherOrderServiceImpl.deductStockAndSave(order)           │   │
│  │        │                                                      │   │
│  │        ├──▶ 1. 扣减库存 (乐观锁 CAS + stock > 0)            │   │
│  │        │                                                      │   │
│  │        ├──▶ 2. 插入订单记录                                  │   │
│  │        │       ├─ 触发 DB 联合唯一索引 (voucher_id, user_id) │   │
│  │        │       └─ 捕获 DuplicateKeyException → 跳过          │   │
│  │        │                                                      │   │
│  │        └──▶ 3. 事务提交                                      │   │
│  └──────────────────────────────────────────────────────────────┘   │
│                                                                     │
│  幂等保护层（重复消息场景）：                                         │
│  1. Lua 脚本 sadd 标记 → 已下单 → 返回 2 → 事务回滚                │
│  2. DB 联合唯一索引 → DuplicateKeyException → 捕获跳过           │
│                                                                     │
└─────────────────────────────────────────────────────────────────────┘
```

### Recommended Project Structure

```
src/main/java/com/sengang/
├── utils/
│   ├── LockTemplate.java                # 新增：锁模板工具类 (D-10, D-11)
│   └── MqConstants.java                 # 已有：RocketMQ 常量
├── service/impl/
│   └── VoucherOrderServiceImpl.java     # 修改：使用 LockTemplate，拆分方法 (D-01, D-02)
├── listener/
│   └── SeckillOrderConsumer.java        # 修改：幂等保护扩展 (D-07, D-08)
└── config/
    └── RedisConfig.java                 # 已有：RedissonClient Bean

src/main/resources/db/
└── hmdp.sql                            # 修改：添加 DB 联合唯一索引 (D-08)
```

### Pattern 1: Redisson 可重入锁 + Watchdog 模式

**What:** 使用 Redisson 的 `tryLock(0, -1, TimeUnit.SECONDS)` 启用 Watchdog 自动续期

**When to use:** 长事务或慢消费场景，避免锁提前释放导致并发问题

**Source:** Context7 Redisson Lock Documentation

```java
// Redisson 锁获取模式（D-04）
RLock lock = redissonClient.getLock("lock:order:" + userId);
boolean isLock = lock.tryLock(0, -1, TimeUnit.SECONDS);
//                  ↑    ↑    ↑
//              waitTime leaseTime unit
//              0=不等待  -1=启用Watchdog

if (!isLock) {
    // 获取锁失败，返回错误
    log.error("获取锁失败: userId={}", userId);
    return;
}

try {
    // 业务逻辑（支持事务内自调用）
    task.run();
} finally {
    // D-05: 无条件释放锁
    lock.unlock();
}
```

**Redisson Watchdog 行为：**
- 默认每 30 秒续期一次（可配置 `Config.lockWatchdogTimeout`）
- 租期设置为 -1 时启用 Watchdog
- 锁持有线程崩溃时，Watchdog 停止，锁自动过期
- 只有锁持有线程可以解锁，否则抛出 `IllegalMonitorStateException`

### Pattern 2: LockTemplate 统一入口模式

**What:** 封装 Redisson 锁获取/释放模式，提供 `executeWithLock()` 方法

**When to use:** 所有需要分布式锁保护的场景，确保锁操作一致性

```java
// LockTemplate.java - 新增工具类 (D-10, D-11)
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

// 使用示例
lockTemplate.executeWithLock("lock:order:" + userId, () -> {
    self.checkOneOrder(voucherOrder);
});
```

### Pattern 3: DB 联合唯一索引幂等模式

**What:** 使用 MySQL 联合唯一索引 + DuplicateKeyException 捕获实现 DB 层幂等

**When to use:** 需要持久化幂等保证的场景，作为 Redis 幂等的补充

```java
// tb_voucher_order 表添加联合唯一索引 (D-08)
// ALTER TABLE tb_voucher_order 
// ADD UNIQUE INDEX uk_voucher_user (voucher_id, user_id);

@Transactional
public void deductStockAndSave(VoucherOrder voucherOrder) {
    Long userId = voucherOrder.getUserId();
    Long voucherId = voucherOrder.getVoucherId();
    
    // 1. 扣减库存（乐观锁 CAS）
    boolean success = seckillVoucherService.update()
        .setSql("stock = stock - 1")
        .eq("voucher_id", voucherId)
        .gt("stock", 0)
        .update();
    
    if (!success) {
        log.error("库存不足: voucherId={}", voucherId);
        return;
    }
    
    // 2. 插入订单记录（触发唯一索引校验）
    try {
        save(voucherOrder);
    } catch (DuplicateKeyException e) {
        // D-08: 捕获联合唯一索引冲突，幂等跳过
        log.warn("用户已下单，幂等跳过: userId={}, voucherId={}", userId, voucherId);
    }
}
```

### Pattern 4: 可重入调用链模式

**What:** 拆分方法形成可重入调用，验证 Redisson 锁可重入特性

**When to use:** 需要验证锁可重入或同一方法多层调用的场景

```java
// VoucherOrderServiceImpl.java - 拆分方法 (D-01, D-02)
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
    // D-02: 可重入调用链 - handleVoucherOrder 已持有锁
    // Redisson 锁支持同一线程可重入，此处不会死锁
    
    Long userId = voucherOrder.getUserId();
    Long voucherId = voucherOrder.getVoucherId();
    
    // 幂等校验：Lua sadd 标记已在 TransactionListener 中写入
    // 此处可查询 DB 或 Redis 标记进行双重校验 (D-07)
    
    // 调用 deductStockAndSave 继续处理
    deductStockAndSave(voucherOrder);
}

@Transactional
public void deductStockAndSave(VoucherOrder voucherOrder) {
    // 扣减库存 + 插入订单（含 DB 唯一索引幂等）
}
```

### Anti-Patterns to Avoid

- **事务内释放锁：** D-06 明确禁止，finally 块中解锁可能在事务提交前执行，导致并发竞态
- **手动管理 Watchdog：** 不应手动实现续期逻辑，Redisson 已提供 Watchdog
- **单层幂等保护：** 仅依赖 Redis 或仅依赖 DB，应使用双层幂等（Redis + DB）
- **绕过 LockTemplate：** 直接调用 `redissonClient.getLock()`，违背 D-11 统一入口要求

## Don't Hand-Roll

| Problem | Don't Build | Use Instead | Why |
|---------|-------------|-------------|-----|
| 分布式锁 | 自定义 Redis SETNX + TTL | Redisson | Watchdog 自动续期、可重入支持、异常安全释放 |
| 锁续期逻辑 | 后台线程定时续期 | Redisson Watchdog | 已内置，避免手动管理 TTL 和线程 |
| 幂等标记 | Redis SETNX | DB 联合唯一索引 | 持久化保证更强，防止 Redis 丢失 |
| 锁获取模式 | 每个 Service 写一遍 | LockTemplate | D-11 要求统一入口，避免新代码绕过并发保护 |

## Runtime State Inventory

> 本阶段为功能增强，不涉及重命名/迁移，跳过此节。

**Step 2.5: SKIPPED** — 无重命名/重构/迁移操作。

## Common Pitfalls

### Pitfall 1: Redisson Watchdog 未启用导致锁提前释放
**What goes wrong:** 使用 `tryLock(0, 10, TimeUnit.SECONDS)` 导致长事务期间锁过期
**Why it happens:** 租期设置为固定值（如 10s），未使用 -1 启用 Watchdog
**How to avoid:** 使用 `tryLock(0, -1, TimeUnit.SECONDS)` 启用 Watchdog
**Warning signs:** 日志中出现重复订单，锁竞争时获取成功但数据不一致

### Pitfall 2: 事务内释放锁导致并发竞态
**What goes wrong:** finally 块中解锁在事务提交前执行，其他线程读到未提交数据
**Why it happens:** 事务未提交但锁已释放，违反锁与事务一致性
**How to avoid:** D-06 禁止事务内释放锁，finally 解锁应在事务外或使用 `TransactionSynchronizationManager.afterCommit()`
**Warning signs:** 高并发下出现超卖或库存扣减不一致

### Pitfall 3: DB 唯一索引未添加导致幂等失效
**What goes wrong:** 重复消息插入订单成功，幂等保护失效
**Why it happens:** 仅依赖 Redis sadd 标记，DB 层无唯一索引约束
**How to avoid:** 执行 DDL 添加 `uk_voucher_user (voucher_id, user_id)` 联合唯一索引
**Warning signs:** 数据库中出现重复的 (voucher_id, user_id) 订单记录

### Pitfall 4: DuplicateKeyException 未捕获导致消息重试
**What goes wrong:** 重复消息触发唯一索引冲突，未捕获异常导致 RocketMQ 重试
**Why it happens:** 未在 `deductStockAndSave()` 中 catch `DuplicateKeyException`
**How to avoid:** 捕获异常并记录日志，幂等跳过，避免抛出异常触发重试
**Warning signs:** RocketMQ 消费者日志中出现重复异常，消息进入死信队列

### Pitfall 5: 可重入调用未形成导致验证失败
**What goes wrong:** LOCK-02 要求验证可重入特性，但方法未拆分无法验证
**Why it happens:** 未按 D-01 拆分 `createVoucherOrder()` 为 `checkOneOrder()` + `deductStockAndSave()`
**How to avoid:** 拆分方法，确保 `handleVoucherOrder()` 和 `checkOneOrder()` 都获取锁
**Warning signs:** 单元测试无法覆盖可重入场景

## Code Examples

### 现有代码结构总结

**VoucherOrderServiceImpl.java 核心方法:**
- `handleVoucherOrder(VoucherOrder)`: 当前锁获取模式，需改为 LockTemplate (D-10, D-11)
- `createVoucherOrder(VoucherOrder)`: 需拆分为 `checkOneOrder()` + `deductStockAndSave()` (D-01)
- `seckillVoucher(Long voucherId)`: 秒杀入口，投递半消息到 RocketMQ

**SeckillOrderTransactionListener.java:**
- `executeLocalTransaction()`: 执行 Lua 预检，成功则写临时标记
- `checkLocalTransaction()`: 回查临时标记，失败则 srem 补偿

**SeckillOrderConsumer.java:**
- `onMessage(SeckillOrderMessage)`: 消费入口，调用 `handleVoucherOrder()`

**RedisConfig.java:**
```java
@Bean
public RedissonClient redissonClient() {
    Config config = new Config();
    String address = "redis://" + redisHost + ":" + redisPort;
    config.useSingleServer().setAddress(address);
    return Redisson.create(config);
}
```

**现有 Redis key 常量 (RedisConstants.java):**
```java
SECKILL_PENDING_KEY_PREFIX = "seckill:order:"
SECKILL_ORDER_KEY_PREFIX = "seckill:order:"
SECKILL_PENDING_TTL_MINUTES = 5L
```

### Lua 脚本结构 (seckill.lua)

```lua
-- ARGV: voucherId, userId, orderId
local voucherId = ARGV[1]
local userId = ARGV[2]
local orderId = ARGV[3]

-- 检查库存
if (tonumber(redis.call('get', stockKey)) <= 0) then
    return 1  -- 库存不足
end

-- D-01: 一人一单 sadd 标记
if (redis.call('sismember', orderKey, userId) == 1) then
    return 2  -- 用户已下单
end

-- 扣减库存 + 写入标记
redis.call('decr', stockKey)
redis.call('sadd', orderKey, userId)
return 0  -- 成功
```

## State of the Art

| Old Approach | Current Approach | When Changed | Impact |
|--------------|------------------|--------------|--------|
| 进程内锁 | Redisson 分布式锁 | Phase 4 | 集群环境下互斥保证 |
| 短 TTL 锁 | Watchdog 自动续期 | Phase 4 | 长事务不会超时释放 |
| 单层幂等（Redis） | 双层幂等（Redis + DB 唯一索引） | Phase 4 | 持久化保证更强 |
| 手动锁管理 | LockTemplate 统一入口 | Phase 4 | 避免新代码绕过并发保护 |

**Deprecated/outdated:**
- `tryLock(0, 10, TimeUnit.SECONDS)`: 使用固定租期，Phase 4 改为 `tryLock(0, -1, TimeUnit.SECONDS)` 启用 Watchdog
- 直接调用 `redissonClient.getLock()`: Phase 4 统一使用 `LockTemplate.executeWithLock()`

## Assumptions Log

| # | Claim | Section | Risk if Wrong |
|---|-------|---------|---------------|
| A1 | Redisson Watchdog 默认每 30 秒续期 | Pattern 1 | 续期间隔可能不匹配业务长事务时长 |
| A2 | 联合唯一索引名称为 `uk_voucher_user` | Pattern 3 | 索引命名可能与现有冲突 |
| A3 | DuplicateKeyException 为标准 JDK 异常 | Pattern 3 | MyBatis-Plus 可能包装异常类型 |

## Open Questions

1. **DB 联合唯一索引名称**
   - What we know: MySQL 联合唯一索引需要命名
   - What's unclear: 索引命名规范，是否与现有索引冲突
   - Recommendation: 使用 `uk_voucher_user` 或检查 `SHOW INDEX FROM tb_voucher_order` 确认无冲突

2. **Redisson Watchdog 续期间隔调优**
   - What we know: 默认每 30 秒续期一次
   - What's unclear: 业务长事务可能超过 30 秒
   - Recommendation: 监控锁续期日志，如出现超时可配置 `Config.lockWatchdogTimeout` 调整

3. **Lua sadd 标记与 DB 唯一索引的关系**
   - What we know: Lua 脚本在 Redis 层写入 sadd 标记
   - What's unclear: 是否存在幂等保护冗余
   - Recommendation: 保留双层幂等，Redis 标记提供快速失败，DB 唯一索引提供持久化保证

## Environment Availability

| Dependency | Required By | Available | Version | Fallback |
|------------|------------|-----------|---------|----------|
| Redis | Redisson 锁 | ✓ (配置) | 6.x | — |
| MySQL | DB 唯一索引 | ✓ (配置) | 5.x | — |
| RocketMQ | 消息传递 | ✓ | 4.9.x | — |
| Java | Redisson 客户端 | ✓ | 21.0.9 | — |
| Maven | 构建测试 |与其他 | 3.9.14 | — |

**Missing dependencies with no fallback:** 无

**Missing dependencies with fallback:** 无

## Validation Architecture

### Test Framework
| Property | Value |
|----------|-------|
| Framework | JUnit 5 + Mockito |
| Config file | 无 — 使用 @BeforeEach 手动构建 |
| Quick run command | `mvn -q test -Dtest=LockTemplateTest` |
| Full suite command | `mvn -q test` |

### Phase Requirements → Test Map
| Req ID | Behavior | Test Type | Automated Command | File Exists? |
|--------|----------|-----------|-------------------|-------------|
| SECK-04 | 重复消息幂等跳过 | integration | `mvn -q test -Dtest=SeckillIdempotencyTest` | ❌ Wave 0 |
| LOCK-01 | Redisson 锁互斥 | unit | `mvn -q test -Dtest=LockTemplateTest#shouldMutualExclude` | ❌ Wave 0 |
| LOCK-02 | 可重入调用验证 | unit | `mvn -q test -Dtest=LockTemplateTest#shouldSupportReentrant` | ❌ Wave 0 |
| LOCK-03 | LockTemplate 统一入口 | unit | `mvn -q test -Dtest=LockTemplateTest#shouldWrapLockOperations` | ❌ Wave 0 |
| LOCK-04 | Watchdog 自动续期 | integration | `mvn -q test -Dtest=WatchdogRenewalTest` | ❌ Wave 0 |
| LOCK-05 | 锁与事务共同保证不超卖 | integration | `mvn -q test -Dtest=SeckillConcurrencyTest` | ❌ Wave 0 |

### Sampling Rate
- **Per task commit:** `mvn -q test -Dtest=*Test`
- **Per wave merge:** `mvn -q test`
- **Phase gate:** Full suite green before `/gsd-verify-work`

### Wave 0 Gaps
- [ ] `src/test/java/com/sengang/utils/LockTemplateTest.java` — LOCK-01, LOCK-02, LOCK-03 核心测试
- [ ] `src/test/java/com/sengang/seckill/SeckillIdempotencyTest.java` — SECK-04 幂等测试
- [ ] `src/test/java/com/sengang/seckill/WatchdogRenewalTest.java` — LOCK-04 Watchdog 测试
- [ ] `src/test/java/com/sengang/seckill/SeckillConcurrencyTest.java` — LOCK-05 并发不超卖测试
- [ ] `src/main/resources/db/hmdp.sql` — 添加 DB 联合唯一索引 DDL 语句

## Security Domain

> `security_enforcement: true` in config.json — 包含此节。

### Applicable ASVS Categories

| ASVS Category | Applies | Standard Control |
|---------------|---------|-----------------|
| V2 Authentication | no | 本阶段无认证逻辑 |
| V3 Session Management | no | 本阶段无会话逻辑 |
| V4 Access Control | no | 本阶段无访问控制 |
| V5 Input Validation | yes | userId 和 voucherId 非空校验（已有） |
| V6 Cryptography | no | 无加密需求 |

### Known Threat Patterns for Locking & Idempotency

| Pattern | STRIDE | Standard Mitigation |
|---------|--------|---------------------|
| 锁竞争导致拒绝服务 | Denial of Service | Redisson 锁超时快速失败，避免阻塞 |
| 重复消息导致重复下单 | Tampering | 双层幂等（Redis + DB 唯一索引） |
| 锁泄漏导致死锁 | Denial of Service | Redisson Watchdog 自动续期，进程崩溃时锁自动过期 |
| 事务提交后锁释放导致竞态 | Tampering | D-06 禁止事务内释放锁 |
| DB 唯一索引失效导致幂等绕过 | Tampering | 联合唯一索引 + DuplicateKeyException 捕获 |

## Sources

### Primary (HIGH confidence)
- `.planning/phases/04-reentrant-locking-and-idempotency/04-CONTEXT.md` — 11 个锁定决策 [VERIFIED: file read]
- `NoteFromVisit/src/main/java/com/sengang/service/impl/VoucherOrderServiceImpl.java` — 现有锁实现 [VERIFIED: file read]
- `NoteFromVisit/src/main/java/com/sengang/listener/SeckillOrderTransactionListener.java` — Lua 预检与补偿 [VERIFIED: file read]
- `NoteFromVisit/src/main/java/com/sengang/listener/SeckillOrderConsumer.java` — 消费入口 [VERIFIED: file read]
- `NoteFromVisit/src/main/resources/seckill.lua` — 一人一单 sadd 实现 [VERIFIED: file read]
- `NoteFromVisit/src/main/java/com/sengang/config/RedisConfig.java` — RedissonClient 配置 [VERIFIED: file read]
- `NoteFromVisit/pom.xml` — 依赖版本 [VERIFIED: file read]
- `NoteFromVisit/src/main/resources/db/hmdp.sql` — 表结构 [VERIFIED: file read]

### Secondary (MEDIUM confidence)
- `.planning/REQUIREMENTS.md` — SECK-04, LOCK-01~LOCK-05 需求定义 [VERIFIED: file read]
- Context7 Redisson Lock Documentation — RLock API、Watchdog 机制 [VERIFIED: Context7 /redisson/redisson]
- Context7 MyBatis-Plus Documentation — getOne 方法、异常处理 [VERIFIED: Context7 /baomidou/mybatis-plus-doc]

### Tertiary (LOW confidence)
- 无 — 全部基于代码库直接分析或 Context7 官方文档

## Metadata

**Confidence breakdown:**
- Standard stack: HIGH — 直接读取 pom.xml 和现有代码
- Architecture: HIGH — 基于 Phase 3 已落地 RocketMQ 和 Redisson 配置
- Pitfalls: HIGH — 基于现有代码结构和锁定决策推导

**Research date:** 2026-04-20
**Valid until:** 30 天（依赖版本稳定）

---

## RESEARCH COMPLETE

**Phase:** 04 - Reentrant Locking and Idempotency
**Confidence:** HIGH

### Key Findings
1. **Redisson 3.13.6 已集成：** RedissonClient 已配置，可直接用于 LockTemplate，需使用 `tryLock(0, -1, TimeUnit.SECONDS)` 启用 Watchdog
2. **方法拆分明确：** 需拆分 `createVoucherOrder()` 为 `checkOneOrder()` + `deductStockAndSave()` 形成可重入调用链
3. **幂等保护补齐：** 当前仅依赖 Lua sadd 标记，需添加 DB 联合唯一索引 + DuplicateKeyException 捕获实现双层幂等
4. **测试基线已有：** Phase 3 已落地嵌入式 Redis 测试（`LocalRedisIntegrationTest`）和 Lua 脚本测试（`SeckillLuaTest`），Phase 4 需新增锁模板和幂等测试

### File Created
`.planning/phases/04-reentrant-locking-and-idempotency/04-RESEARCH.md`

### Confidence Assessment
| Area | Level | Reason |
|------|-------|--------|
| Standard Stack | HIGH | 直接读取 pom.xml 确认 Redisson、MyBatis-Plus、RocketMQ 版本 |
| Architecture | HIGH | 基于 Phase 3 已落地 RocketMQ 和 Redisson 配置 |
| Pitfalls | HIGH | 基于现有代码结构和锁定决策推导 |

### Open Questions
1. DB 联合唯一索引命名规范（建议 `uk_voucher_user`）
2. Redisson Watchdog 续期间隔调优（默认 30s，可能需根据业务调整）
3. Lua sadd 标记与 DB 唯一索引的幂等层关系（建议保留双层）

### Ready for Planning
Research complete. Planner can now create PLAN.md files with full context of Redisson Watchdog behavior, LockTemplate pattern, DB unique index idempotency, and method splitting for reentrant verification.
