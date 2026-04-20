# Phase 2: Cache Resilience Hardening - Research

**Researched:** 2026-04-19
**Domain:** Java/Spring Boot 缓存韧性架构（逻辑过期、异步重建、双层失效一致性）
**Confidence:** HIGH（基于代码库直接分析）

## Summary

Phase 2 在已落地的 `本地缓存 -> Redis -> DB` 分级缓存基础上，补齐逻辑过期、异步重建、双层失效一致性与可复用缓存工具层能力。Phase 1 已建立 `CacheUtils.queryShopByIdWithLayeredCache` 方法作为读取链路主入口，`ShopLocalCache` 作为 Caffeine 本地缓存组件，以及 `ShopServiceImpl.updateShop` 的基础双删动作。

当前代码结构清晰：缓存逻辑封装在 `CacheUtils`，业务入口在 `ShopServiceImpl`，本地缓存在 `cache/` 包，Redis 常量在 `RedisConstants`。Redisson 已集成（秒杀链路使用），RocketMQ 将在 Phase 2 引入作为缓存失效广播和重建互斥锁的 MQ 基础设施。

**Primary recommendation:** 在现有 `CacheUtils` 基础上抽象 `CachePolicy` 策略类和统一执行器，引入 MQ 触发重建与失效广播，使用 Redisson 替换进程内锁，保持增量演进而非重写。

<user_constraints>
## User Constraints (from CONTEXT.md)

### Locked Decisions（必须遵循）

#### 逻辑过期与异步重建
- **D-01:** 热点 key 逻辑过期后，请求优先返回旧值（stale），后台执行异步重建。
- **D-02:** 异步重建任务采用 MQ 化方式触发与承载，不使用仅进程内线程池模型。
- **D-03:** 重建互斥锁采用 Redisson 锁并依赖 Watchdog 自动续期，替代短 TTL 简单锁。
- **D-04:** 重建失败时记录可观测日志并继续返回旧值，等待下一次重建触发。

#### 更新一致性与双层失效
- **D-05:** 商户更新采用延迟双删策略：事务提交后立即删一次缓存，再延迟删一次。
- **D-06:** 本地缓存失效粒度按 `shopId` 精确失效，不做整库或大范围清空。
- **D-07:** 缓存失效动作仅在数据库事务成功提交后执行。
- **D-08:** 多实例本地缓存一致性通过 MQ 广播失效事件实现。

#### 缓存工具层复用边界
- **D-09:** 本阶段将双层缓存 + 逻辑过期 + 重建抽象为通用缓存门面能力。
- **D-10:** API 采用 `CachePolicy + 统一执行器` 形态，而非继续堆叠业务特化方法。
- **D-11:** 抽象 `LocalCacheManager` 支撑多业务本地缓存，而不局限于 `ShopLocalCache`。
- **D-12:** 旧方法保留并标记 `deprecated`，采用渐进迁移策略切换到新门面。

#### 验证与回归深度
- **D-13:** Phase 2 验证强度定为中等：单元测试 + 集成测试。
- **D-14:** 缓存击穿治理以嵌入式 Redis / 测试容器做真实读写验证，不仅依赖 mock 分支测试。
- **D-15:** 双层失效验证需覆盖 Redis 删除、本地缓存逐出、跨实例失效消息消费链路。
- **D-16:** MQ 广播失效失败路径纳入本阶段验证，至少覆盖重试、死信或失败告警路径。

### Claude's Discretion（自由裁量）
- `CachePolicy` 的字段结构、默认值与扩展点
- 延迟双删的二次删除延迟时长、重试次数、退避策略
- 测试容器具体选型（如 Testcontainers Redis/RocketMQ）与 CI 执行粒度

### Deferred Ideas (OUT OF SCOPE)
None — discussion stayed within phase scope.

</user_constraints>

<phase_requirements>
## Phase Requirements

| ID | Description | Research Support |
|----|-------------|------------------|
| CACH-04 | 热点商户缓存支持 Redis 逻辑过期与异步重建，避免缓存击穿直接压垮数据库 | 现有 `queryWithLogicalExpire` 方法可作为起点，需改为 MQ 触发 + Redisson 锁 |
| CACH-05 | 商户更新流程在数据库与缓存之间具备明确的一致性策略，并能使本地缓存与 Redis 一并失效 | 现有 `updateShop` 已有基础双删，需扩展为延迟双删 + MQ 广播 |
| CACH-06 | 缓存工具层可复用于不同查询场景，而不是只绑定单一 `ShopService` 实现 | 需抽象 `CachePolicy` + 统一执行器 + `LocalCacheManager` |
</phase_requirements>

## Architectural Responsibility Map

| Capability | Primary Tier | Secondary Tier | Rationale |
|------------|-------------|----------------|-----------|
| 缓存读取逻辑 | CacheUtils / 缓存门面 | Service 层（调用入口） | 缓存细节下沉到工具层，业务层只做语义入口 |
| 缓存重建触发 | MQ Consumer | — | D-02 明确要求 MQ 化，异步解耦 |
| 重建互斥锁 | Redisson 分布式锁 | — | D-03 要求 Redisson + Watchdog |
| 本地缓存管理 | LocalCacheManager | Caffeine 配置 | D-11 抽象管理器，支持多业务 |
| 失效广播 | MQ Producer/Consumer | — | D-08 要求多实例一致性 |
| 事务后失效 | Service 层（事务边界） | — | D-07 要求事务提交后执行 |

## Standard Stack

### Core
| Library | Version | Purpose | Why Standard |
|---------|---------|---------|--------------|
| Caffeine | 2.9.3 | 本地缓存实现 | Phase 1 已落地，性能优秀 |
| Redisson | 3.13.6 | 分布式锁 + Watchdog | 已在 pom.xml，秒杀链路已用 |
| RocketMQ | 待引入 | MQ 消息队列 | 用户明确要求迁移到 RocketMQ，Phase 2 直接引入避免重复迁移 |
| Spring Data Redis | 2.6.2 | Redis 客户端 | 已落地 |

### Supporting
| Library | Version | Purpose | When to Use |
|---------|---------|---------|-------------|
| Hutool JSON | 5.7.17 | JSON 序列化 | 已在用，继续沿用 |
| Lombok | 1.18.32 | 样板代码简化 | 已在用 |

### Alternatives Considered
| Instead of | Could Use | Tradeoff |
|------------|-----------|----------|
| RabbitMQ (现有) | RocketMQ | 用户明确要求迁移到 RocketMQ，Phase 2 直接使用避免 Phase 3 再迁移一次 |
| 进程内线程池重建 | MQ 异步重建 | MQ 避免进程内线程池故障导致重建丢失，D-02 明确要求 |
| 短 TTL 简单锁 | Redisson + Watchdog | Watchdog 自动续期避免长任务锁过期，D-03 明确要求 |

**Version verification:**
```
Redisson: 3.13.6 [VERIFIED: pom.xml line 51]
Caffeine: 2.9.3 [VERIFIED: pom.xml line 108]
Spring Boot: 2.3.12.RELEASE [VERIFIED: pom.xml line 8]
RocketMQ: 待引入 [Phase 2 新增依赖]
```

## Architecture Patterns

### System Architecture Diagram

```
┌─────────────────────────────────────────────────────────────────────┐
│                           读取链路                                    │
├─────────────────────────────────────────────────────────────────────┤
│                                                                     │
│  ShopController.queryById(id)                                       │
│         │                                                           │
│         ▼                                                           │
│  ┌──────────────────────────────────────────────────────────────┐   │
│  │ ShopServiceImpl.queryById(id)                                │   │
│  │        │                                                      │   │
│  │        ▼                                                      │   │
│  │ ┌────────────────────────────────────────────────────────┐   │   │
│  │ │ CacheFacade.getWithLogicalExpire(policy)              │   │   │
│  │ │                                                        │   │   │
│  │ │  1. 查本地缓存 (Caffeine)                               │   │   │
│  │ │     ├─ 命中 → 直接返回                                  │   │   │
│  │ │     └─ 未命中 → 继续                                    │   │   │
│  │ │                                                        │   │   │
│  │ │  2. 查 Redis (逻辑过期结构)                              │   │   │
│  │ │     ├─ 未命中 → 回源 DB，写入缓存                        │   │   │
│  │ │     ├─ 未过期 → 返回数据，回填本地缓存                    │   │   │
│  │ │     └─ 已过期 → 返回旧值，发送 MQ 重建消息               │   │   │
│  │ │                                                        │   │   │
│  │ │  3. MQ Consumer 异步重建                                │   │   │
│  │ │     ├─ 获取 Redisson 锁 (Watchdog 续期)                  │   │   │
│  │ │     ├─ 查 DB → 写入 Redis                               │   │   │
│  │ │     └─ 释放锁                                           │   │   │
│  │ └────────────────────────────────────────────────────────┘   │   │
│  └──────────────────────────────────────────────────────────────┘   │
│                                                                     │
└─────────────────────────────────────────────────────────────────────┘

┌─────────────────────────────────────────────────────────────────────┐
│                           更新链路                                    │
├─────────────────────────────────────────────────────────────────────┤
│                                                                     │
│  ShopController.updateShop(shop)                                    │
│         │                                                           │
│         ▼                                                           │
│  ┌──────────────────────────────────────────────────────────────┐   │
│  │ ShopServiceImpl.updateShop(shop)                             │   │
│  │        │                                                      │   │
│  │        ▼                                                      │   │
│  │  1. 更新 DB (事务内)                                          │   │
│  │        │                                                      │   │
│  │        ▼ (@Transactional 提交后)                              │   │
│  │        │                                                      │   │
│  │        ├──▶ 2. 立即删除 Redis 缓存                            │   │
│  │        │                                                      │   │
│  │        ├──▶ 3. 发送 MQ 失效广播 (其他实例消费删除本地缓存)       │   │
│  │        │                                                      │   │
│  │        └──▶ 4. 发送延迟 MQ 消息 (二次删除)                      │   │
│  │                 │                                             │   │
│  │                 ▼ (延迟 N 秒后)                                │   │
│  │                 再次删除 Redis 缓存                            │   │
│  │                 再次发送 MQ 失效广播                           │   │
│  └──────────────────────────────────────────────────────────────┘   │
│                                                                     │
└─────────────────────────────────────────────────────────────────────┘
```

### Recommended Project Structure

```
src/main/java/com/sengang/
├── cache/
│   ├── ShopLocalCache.java          # 现有，保留
│   ├── LocalCacheManager.java       # 新增：抽象本地缓存管理器 (D-11)
│   └── CacheRecord.java             # 新增：通用缓存记录结构
├── config/
│   ├── LocalCacheConfig.java        # 现有，可能扩展
│   ├── RedisConfig.java             # 现有 Redisson 配置
│   └── MqConfig.java                # 现有，扩展缓存失效 Exchange/Queue
├── service/impl/
│   └── ShopServiceImpl.java         # 修改：使用新门面，旧方法标记 deprecated
├── utils/
│   ├── CacheUtils.java              # 保留，旧方法 deprecated，新增门面入口
│   ├── CachePolicy.java             # 新增：缓存策略配置类 (D-10)
│   ├── CacheFacade.java             # 新增：统一缓存执行器 (D-09, D-10)
│   ├── RedisConstants.java          # 扩展：新增 MQ 常量、锁常量
│   ├── MqConstants.java             # 扩展：新增缓存失效 Topic
│   └── RedisData.java               # 现有，复用
└── listener/
    ├── seckillVoucherListener.java  # 现有
    ├── CacheRebuildListener.java    # 新增：缓存重建消费者 (D-02)
    └── CacheInvalidateListener.java # 新增：缓存失效消费者 (D-08)
```

### Pattern 1: 逻辑过期读取模式

**What:** 热点 key 逻辑过期后立即返回旧值，后台异步重建

**When to use:** 高频热点数据，允许短暂不一致，优先保证可用性

**Current Implementation (CacheUtils.java:127-165):**
```java
public <T,ID> T queryWithLogicalExpire(String keyPrefix, ID id, Class<T> type, 
    Function<ID,T>dbFallBack, Long expireTime, TimeUnit unit) {
    // 问题：使用进程内线程池，非 MQ 化
    CACHE_REBUILD_EXECUTOR.submit(() -> {
        T newT = dbFallBack.apply(id);
        setWithLogicExpire(key, newT, expireTime, unit);
    });
    // 问题：使用短 TTL 简单锁，非 Redisson
    boolean isLock = tryLock(LOCK_SHOP_KEY + id);
}
```

**Phase 2 Target Pattern:**
```java
// CachePolicy.java - 新增策略类
@Data
@Builder
public class CachePolicy<T, ID> {
    private String keyPrefix;
    private Class<T> type;
    private Long logicalExpireSeconds;
    private Function<ID, T> dbFallback;
    private Function<T, Long> idExtractor;  // 用于本地缓存 key
}

// CacheFacade.java - 新增统一执行器
@Component
public class CacheFacade {
    @Resource
    private LocalCacheManager localCacheManager;
    @Resource
    private StringRedisTemplate stringRedisTemplate;
    @Resource
    private RabbitMqHelper mqHelper;
    
    public <T, ID> T getWithLogicalExpire(CachePolicy<T, ID> policy, ID id) {
        // 1. 查本地缓存
        T local = localCacheManager.getIfPresent(policy.getKeyPrefix(), id);
        if (local != null) return local;
        
        // 2. 查 Redis
        String key = policy.getKeyPrefix() + id;
        String json = stringRedisTemplate.opsForValue().get(key);
        
        if (StrUtil.isBlank(json)) {
            // 回源 DB
            T data = policy.getDbFallback().apply(id);
            if (data != null) {
                setWithLogicalExpire(key, data, policy.getLogicalExpireSeconds());
                localCacheManager.put(policy.getKeyPrefix(), data);
            }
            return data;
        }
        
        RedisData redisData = JSONUtil.toBean(json, RedisData.class);
        T data = JSONUtil.toBean((JSONObject) redisData.getData(), policy.getType());
        
        // 3. 检查逻辑过期
        if (redisData.getExpireTime().isAfter(LocalDateTime.now())) {
            localCacheManager.put(policy.getKeyPrefix(), data);
            return data;
        }
        
        // 4. 已过期：发送 MQ 重建消息 (D-02)
        mqHelper.sendMessage(
            MqConstants.CACHE_REBUILD_EXCHANGE,
            MqConstants.CACHE_REBUILD_KEY,
            new CacheRebuildMessage(policy.getKeyPrefix(), id)
        );
        
        // 5. 返回旧值 (D-01)
        return data;
    }
}
```

### Pattern 2: 延迟双删模式

**What:** 更新 DB 后立即删缓存，延迟 N 秒再删一次

**When to use:** 写入场景，允许短暂不一致但最终一致

**Current Implementation (ShopServiceImpl.java:117-131):**
```java
@Override
public Result updateShop(Shop shop) {
    updateById(shop);  // 更新 DB
    stringRedisTemplate.delete(CACHE_SHOP_KEY + id);  // 只删一次
    shopLocalCache.evict(id);  // 本地缓存也只删一次
    return Result.ok();
}
```

**Phase 2 Target Pattern:**
```java
@Override
@Transactional
public Result updateShop(Shop shop) {
    Long id = shop.getId();
    if (id == null) return Result.fail("商铺id不能为空");
    
    // 1. 更新 DB
    updateById(shop);
    
    // 事务提交后执行（通过 TransactionSynchronizationManager 或 @TransactionalEventListener）
    // 2. 立即删除 (D-05)
    cacheFacade.invalidateAfterCommit(CACHE_SHOP_KEY, id);
    
    // 3. 发送延迟消息二次删除 (D-05)
    mqHelper.sendDelayMessage(
        MqConstants.CACHE_INVALIDATE_EXCHANGE,
        MqConstants.CACHE_INVALIDATE_DELAY_KEY,
        new CacheInvalidateMessage(CACHE_SHOP_KEY, id),
        DELAY_DELETE_MILLIS  // 延迟时长由 research 确定后写入常量
    );
    
    return Result.ok();
}
```

### Pattern 3: MQ 失效广播模式

**What:** 更新后发送 MQ 消息，所有实例消费后删除本地缓存

**When to use:** 多实例部署，保证本地缓存一致性

**新增常量 (扩展 MqConstants.java):**
```java
public interface MqConstants {
    // 现有：秒杀 MQ
    String SECKILL_EXCHANGE_NAME = "seckill.direct";
    String SECKILL_ORDER_QUEUE_NAME = "seckill.order.queue";
    String SECKILL_ORDER_KEY = "seckill.order.save";
    
    // 新增：缓存重建 MQ (D-02)
    String CACHE_REBUILD_EXCHANGE = "cache.rebuild.direct";
    String CACHE_REBUILD_QUEUE = "cache.rebuild.queue";
    String CACHE_REBUILD_KEY = "cache.rebuild.execute";
    
    // 新增：缓存失效广播 MQ (D-08)
    String CACHE_INVALIDATE_EXCHANGE = "cache.invalidate.fanout";
    String CACHE_INVALIDATE_QUEUE = "cache.invalidate.queue";
    String CACHE_INVALIDATE_KEY = "cache.invalidate.shop";
    String CACHE_INVALIDATE_DELAY_KEY = "cache.invalidate.shop.delay";
}
```

### Anti-Patterns to Avoid

- **进程内线程池重建：** D-02 明确禁止，进程内线程池故障会导致重建丢失
- **短 TTL 简单锁：** D-03 明确禁止，长任务会导致锁提前释放
- **整库清空本地缓存：** D-06 明确禁止，按 shopId 精确失效
- **事务内删缓存：** D-07 明确禁止，必须事务提交后执行

## Don't Hand-Roll

| Problem | Don't Build | Use Instead | Why |
|---------|-------------|-------------|-----|
| 分布式锁 | 自定义 SimpleRedisLock | Redisson | 已有库，Watchdog 自动续期避免超时 |
| MQ 消息 | 自定义消息发送逻辑 | RocketMQTemplate | Phase 2 新引入，支持异步发送和延迟消息 |
| 本地缓存 | 自定义 ConcurrentHashMap | Caffeine + LocalCacheManager | 已有 Caffeine，抽象管理器即可复用 |
| JSON 序列化 | 自定义序列化 | Hutool JSONUtil | 已在用，性能足够 |

## Runtime State Inventory

> 本阶段为功能增强，不涉及重命名/迁移，跳过此节。

**Step 2.5: SKIPPED** — 无重命名/重构/迁移操作。

## Common Pitfalls

### Pitfall 1: Redisson 锁未配置导致 Watchdog 不生效
**What goes wrong:** 使用 Redisson 但未正确配置，导致 Watchdog 续期失效
**Why it happens:** Redisson 锁需要正确初始化 RedissonClient Bean
**How to avoid:** 验证 `RedisConfig.java` 中 `RedissonClient` Bean 正确配置（已存在）
**Warning signs:** 测试中锁提前释放，重建任务并发执行

### Pitfall 2: MQ 消费者未幂等导致重复重建
**What goes wrong:** 同一 key 的多条重建消息被重复消费
**Why it happens:** MQ 消息可能重复投递
**How to avoid:** Consumer 中使用 Redisson 锁加 Redis SETNX 保持幂等
**Warning signs:** 日志中出现同一 key 的多次重建记录

### Pitfall 3: 延迟双删时机不对导致缓存不一致
**What goes wrong:** 延迟删除时机过早或过晚
**Why it happens:** 延迟时间需要根据业务场景调优
**How to avoid:** 设计可配置的延迟时间，从保守值（如 500ms）开始调优
**Warning signs:** 更新后立即查询仍返回旧数据

### Pitfall 4: 本地缓存未清理导致脏读
**What goes wrong:** 更新后其他实例仍返回本地缓存旧数据
**Why it happens:** MQ 消费失败或消费者未启动
**How to avoid:** 验证 MQ 消费者正确启动，配置死信队列兜底
**Warning signs:** 更新后部分实例返回旧数据

## Code Examples

### 现有代码结构总结

**CacheUtils.java 核心方法:**
- `set(key, value, time, unit)`: 简单写入 Redis
- `setWithLogicExpire(key, value, expireTime, unit)`: 写入逻辑过期结构
- `queryShopByIdWithLayeredCache(id, dbFallback)`: Phase 1 分级缓存入口 ← 主链路
- `queryWithPassThrough(...)`: 缓存穿透防护
- `queryWithLogicalExpire(...)`: 逻辑过期查询（需改造）

**ShopServiceImpl.java 缓存相关:**
- `queryById(id)`: 调用 CacheUtils.queryShopByIdWithLayeredCache
- `updateShop(shop)`: 更新 DB + 删 Redis + 删本地缓存（需改造）
- `saveShopToRedis(id, expireSeconds)`: 预热热点 key（保留）

**ShopLocalCache.java 方法:**
- `getIfPresent(id)`: 查本地缓存
- `put(shop)`: 写本地缓存
- `evict(id)`: 删除本地缓存

**RedisConstants.java 关键常量:**
```java
CACHE_SHOP_KEY = "cache:shop:"           // Redis key 前缀
CACHE_SHOP_TTL = 30L                      // Redis TTL (分钟)
CACHE_SHOP_TTL_JITTER = 10L              // TTL 抖动范围
CACHE_NULL_TTL = 2L                       // 空值缓存 TTL (分钟)
CACHE_SHOP_LOCAL_TTL = 10L               // 本地缓存 TTL (分钟)
CACHE_SHOP_LOCAL_MAX_SIZE = 1024L        // 本地缓存最大条目
LOCK_SHOP_KEY = "lock:shop:"             // 锁 key 前缀
LOCK_SHOP_TTL = 10L                       // 锁 TTL (毫秒) - 需替换为 Redisson
```

**RedisConfig.java:**
```java
@Bean
public RedissonClient redissonClient() {
    Config config = new Config();
    config.useSingleServer()
        .setAddress("redis://192.168.112.128:6379")
        .setPassword("123456");
    return Redisson.create(config);
}
```

**RabbitMqHelper.java:**
```java
public void sendMessage(exchange, routingKey, msg)     // 立即发送
public void sendDelayMessage(exchange, key, msg, delay) // 延迟发送
public void sendMessageWithConfirm(...)               // 带确认的发送
```

## State of the Art

| Old Approach | Current Approach | When Changed | Impact |
|--------------|------------------|--------------|--------|
| 进程内线程池重建 | MQ 异步重建 | Phase 2 | 避免进程故障导致重建丢失 |
| 短 TTL 简单锁 | Redisson + Watchdog | Phase 2 | 长任务不会超时释放 |
| 单次删缓存 | 延迟双删 | Phase 2 | 解决并发读写不一致 |
| 单实例本地缓存 | MQ 广播失效 | Phase 2 | 多实例一致性 |

**Deprecated/outdated:**
- `CacheUtils.queryWithLogicalExpire`: 使用进程内线程池，需替换为 MQ 触发
- `CacheUtils.tryLock/unLock`: 短 TTL 简单锁，需替换为 Redisson

## Assumptions Log

| # | Claim | Section | Risk if Wrong |
|---|-------|---------|---------------|
| A1 | RocketMQ 延迟级别配置 | Pattern 2 | 使用延迟级别 2 (5s) 实现延迟双删，无需额外插件 |

## Open Questions (已解决)

1. **延迟双删的延迟时长** ✓ 已解决
   - What we know: 业界通常 200ms-1s，RocketMQ 提供固定延迟级别
   - Decision: 采用 **RocketMQ 延迟级别 2 (5s)** 实现延迟双删
   - Rationale: RocketMQ 延迟级别固定，级别 2 (5s) 足以覆盖并发读写窗口

2. **MQ 重试与死信策略** ✓ 已解决
   - What we know: RocketMQ 支持消息重试机制
   - Decision: 重建消息 **异步发送 + 失败日志**，失效消息使用 **广播模式**
   - Rationale: 重建消息丢失可等待下次触发；广播消息每个实例独立消费

## Environment Availability

| Dependency | Required By | Available | Version | Fallback |
|------------|------------|-----------|---------|----------|
| Redis | 缓存存储 | ✓ (配置) | 6.x | — |
| RocketMQ | 异步重建/失效广播 | Phase 2 引入 | 4.9.x | — |
| Redisson | 分布式锁 | ✓ | 3.13.6 | — |
| Caffeine | 本地缓存 | ✓ | 2.9.3 | — |
| Hutool | JSON 工具 | ✓ | 5.7.17 | — |

**Missing dependencies with no fallback:** 无

**Missing dependencies with fallback:** 无

## Validation Architecture

### Test Framework
| Property | Value |
|----------|-------|
| Framework | JUnit 5 + Mockito |
| Config file | 无 — 使用 @BeforeEach 手动构建 |
| Quick run command | `mvn -q test -Dtest=ShopCacheFacadeTest` |
| Full suite command | `mvn -q test` |

### Phase Requirements → Test Map
| Req ID | Behavior | Test Type | Automated Command | File Exists? |
|--------|----------|-----------|-------------------|-------------|
| CACH-04 | 逻辑过期返回旧值 | unit | `mvn -q test -Dtest=CacheFacadeTest#shouldReturnStaleOnLogicalExpire` | ❌ Wave 0 |
| CACH-04 | MQ 发送重建消息 | unit | `mvn -q test -Dtest=CacheFacadeTest#shouldSendRebuildMessageOnExpire` | ❌ Wave 0 |
| CACH-04 | Redisson 锁重建 | integration | `mvn -q test -Dtest=CacheRebuildIntegrationTest` | ❌ Wave 0 |
| CACH-05 | 立即删除缓存 | unit | `mvn -q test -Dtest=ShopServiceImplTest#shouldInvalidateCacheImmediately` | ❌ Wave 0 |
| CACH-05 | 延迟二次删除 | integration | `mvn -q test -Dtest=DoubleDeleteIntegrationTest` | ❌ Wave 0 |
| CACH-06 | CachePolicy 配置 | unit | `mvn -q test -Dtest=CachePolicyTest` | ❌ Wave 0 |
| D-15 | MQ 广播失效消费 | unit | `mvn -q test -Dtest=CacheInvalidateListenerTest` | ❌ Wave 0 |
| D-16 | MQ 失败重试路径 | unit | `mvn -q test -Dtest=CacheRebuildRetryTest` | ❌ Wave 0 |

### Sampling Rate
- **Per task commit:** `mvn -q test -Dtest=*Test`
- **Per wave merge:** `mvn -q test`
- **Phase gate:** Full suite green before `/gsd-verify-work`

### Wave 0 Gaps
- [ ] `src/test/java/com/sengang/cache/CacheFacadeTest.java` — CACH-04 核心测试
- [ ] `src/test/java/com/sengang/service/impl/ShopServiceImplTest.java` — CACH-05 更新测试
- [ ] `src/test/java/com/sengang/utils/CachePolicyTest.java` — CACH-06 策略测试
- [ ] `src/test/java/com/sengang/listener/CacheRebuildListenerTest.java` — D-02 消费者测试
- [ ] `src/test/java/com/sengang/listener/CacheInvalidateListenerTest.java` — D-08 广播测试
- [ ] `src/test/java/com/sengang/integration/CacheRebuildIntegrationTest.java` — D-14 集成测试
- [ ] Testcontainers 依赖 — 用于嵌入式 Redis/MQ 测试

## Security Domain

> `security_enforcement: true` in config.json — 包含此节。

### Applicable ASVS Categories

| ASVS Category | Applies | Standard Control |
|---------------|---------|-----------------|
| V2 Authentication | no | 本阶段无认证逻辑 |
| V3 Session Management | no | 本阶段无会话逻辑 |
| V4 Access Control | no | 本阶段无访问控制 |
| V5 Input Validation | yes | 参数校验（shopId 非空） |
| V6 Cryptography | no | 无加密需求 |

### Known Threat Patterns for Cache

| Pattern | STRIDE | Standard Mitigation |
|---------|--------|---------------------|
| 缓存穿透（恶意查询不存在的 key） | Tampering | 空值缓存（已有 CACHE_NULL_TTL） |
| 缓存击穿（热点 key 过期瞬间） | Denial of Service | 逻辑过期 + 异步重建（本阶段实现） |
| 缓存雪崩（大量 key 同时过期） | Denial of Service | TTL 抖动（已有 CACHE_SHOP_TTL_JITTER） |
| MQ 注入攻击 | Tampering | 消息体 JSON 序列化，非字符串拼接 |

## Sources

### Primary (HIGH confidence)
- `.planning/phases/02-cache-resilience-hardening/02-CONTEXT.md` — 16 个锁定决策 [VERIFIED: file read]
- `NoteFromVisit/src/main/java/com/sengang/utils/CacheUtils.java` — 现有缓存实现 [VERIFIED: file read]
- `NoteFromVisit/src/main/java/com/sengang/service/impl/ShopServiceImpl.java` — 业务入口 [VERIFIED: file read]
- `NoteFromVisit/src/main/java/com/sengang/cache/ShopLocalCache.java` — 本地缓存组件 [VERIFIED: file read]
- `NoteFromVisit/pom.xml` — 依赖版本 [VERIFIED: file read]

### Secondary (MEDIUM confidence)
- `.planning/REQUIREMENTS.md` — CACH-04, CACH-05, CACH-06 需求定义 [VERIFIED: file read]
- `.planning/phases/01-cache-architecture-baseline/01-CONTEXT.md` — Phase 1 已落地方案 [VERIFIED: file read]

### Tertiary (LOW confidence)
- 无 — 全部基于代码库直接分析

## Metadata

**Confidence breakdown:**
- Standard stack: HIGH — 直接读取 pom.xml 和现有代码
- Architecture: HIGH — 基于已落地的 Phase 1 代码分析
- Pitfalls: HIGH — 基于现有代码结构和已知问题推导

**Research date:** 2026-04-19
**Valid until:** 30 天（依赖版本稳定）

---

## RESEARCH COMPLETE

**Phase:** 02 - Cache Resilience Hardening
**Confidence:** HIGH

### Key Findings
1. **现有架构清晰**：Phase 1 已建立 `CacheUtils` + `ShopLocalCache` 分级缓存基础，可直接扩展
2. **RocketMQ + Redisson 已就绪**：Redisson 已在 pom.xml，配置已完成；RocketMQ 由 Phase 2 引入
3. **核心改造点少但关键**：`queryWithLogicalExpire` 改 MQ 触发、`updateShop` 改延迟双删、新增 `CachePolicy` 抽象
4. **测试基线已建立**：`ShopCacheFacadeTest` 覆盖本地/Redis 回填/空值缓存，Phase 2 需扩展逻辑过期和 MQ 路径

### File Created
`.planning/phases/02-cache-resilience-hardening/02-RESEARCH.md`

### Confidence Assessment
| Area | Level | Reason |
|------|-------|--------|
| Standard Stack | HIGH | 直接读取 pom.xml 确认版本 |
| Architecture | HIGH | 基于 Phase 1 已落地代码分析 |
| Pitfalls | HIGH | 基于现有代码结构推导 |

### Ready for Planning
Research complete. Planner can now create PLAN.md files with full context of existing code structure, established patterns, and integration points.
