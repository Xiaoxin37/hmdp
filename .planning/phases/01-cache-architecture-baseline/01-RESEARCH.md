# Phase 1: Cache Architecture Baseline - Research

**Researched:** 2026-04-19
**Domain:** Brownfield Spring Boot cache architecture for hot shop detail reads
**Confidence:** HIGH

<user_constraints>
## User Constraints (from CONTEXT.md)

### Locked Decisions
- Phase 1 使用 `Caffeine` 作为本地缓存实现，不使用自定义 `ConcurrentHashMap` 方案。
- 商户热点查询统一固定为 `本地缓存 -> Redis -> 数据库` 的读取顺序。
- 查询主链路要尽量收口到统一缓存工具层或统一缓存门面中，而不是继续把缓存判断散落在 `ShopServiceImpl` 里。
- `ShopServiceImpl` 保留业务语义入口，但缓存细节由抽象后的工具层负责承接。
- Phase 1 只覆盖 `shop queryById` 这个热点详情查询入口，作为分级缓存架构的首个标准样板。
- 秒杀库存虽然也是热点数据，但它属于高并发写场景，不纳入本阶段的本地分级缓存范围。
- Phase 1 需要预埋统一的本地缓存失效接口或失效抽象，但完整双层失效闭环留给 Phase 2。

### the agent's Discretion
- 本地缓存 key 结构、容量上限、过期细节和序列化边界
- 是扩展现有 `CacheUtils` 还是新增缓存门面类
- 是否对空值结果做短 TTL 的本地缓存

### Deferred Ideas (OUT OF SCOPE)
- 将分级缓存扩展到更多商户查询接口
- 双层缓存失效闭环、逻辑过期重建和更新一致性增强
- 分级缓存预热、批量刷新和更系统的命中率观测
</user_constraints>

<architectural_responsibility_map>
## Architectural Responsibility Map

| Capability | Primary Tier | Secondary Tier | Rationale |
|------------|-------------|----------------|-----------|
| `shop queryById` 本地缓存命中 | API/Backend | — | 本地缓存运行在 Spring Boot 进程内，直接服务热点读请求 |
| Redis 缓存读取与回源 | API/Backend | Database/Storage | Service/工具层决定是否回源 Redis 与数据库 |
| 商铺详情数据库回退 | Database/Storage | API/Backend | 数据库存储真值，后端负责回退与回填 |
| 缓存失效接口预埋 | API/Backend | — | 更新链路仍由后端 service 负责对接后续失效机制 |
</architectural_responsibility_map>

<research_summary>
## Summary

当前仓库里，商户详情查询已经有 Redis 层的缓存治理雏形，但职责边界还比较混杂。`ShopServiceImpl.queryById()` 直接选择 `CacheUtils.queryWithLogicalExpire()`，而 `CacheUtils` 同时承担了 Redis 读写、空值缓存、逻辑过期、重建线程池和简单互斥锁等职责，导致“业务入口”和“缓存基础设施”之间没有清晰的分层。

从当前代码模式看，Phase 1 最合适的演进方式不是推翻现有 `CacheUtils`，而是在它附近收口出一个更明确的“双层缓存门面”：由本地缓存组件负责进程内热点命中，由 Redis 工具逻辑负责空值缓存与回源，再由 `ShopServiceImpl` 只保留业务语义入口。这样能最大化复用已有 Redis 缓存模式，又不会让 `ShopServiceImpl` 继续膨胀。

**Primary recommendation:** 新增 `Caffeine` 依赖和商铺本地缓存组件，围绕 `shop queryById` 抽出统一双层缓存查询入口，并在同一阶段补上 TTL 抖动、空值策略和失效接口抽象。
</research_summary>

<standard_stack>
## Standard Stack

### Core
| Library | Version | Purpose | Why Standard |
|---------|---------|---------|--------------|
| Spring Boot 2.3.x | Existing | 承载 Service、配置和缓存组件装配 | 当前仓库既有技术栈，改动成本最低 |
| Redis (`StringRedisTemplate`) | Existing | 二级缓存、空值缓存、后续逻辑过期承载 | 当前热点查询已建立在 Redis key 体系上 |
| Caffeine | To add | 一级本地缓存 | 满足 Phase 1 已锁定的本地缓存技术路线 |

### Supporting
| Library | Version | Purpose | When to Use |
|---------|---------|---------|-------------|
| Hutool JSON | Existing | 对象与 JSON 转换 | 继续兼容现有 Redis 字符串缓存实现 |
| Existing `CacheUtils` | Existing | Redis 层缓存工具 | 适合演进为双层缓存门面的底座，而非直接废弃 |

### Alternatives Considered
| Instead of | Could Use | Tradeoff |
|------------|-----------|----------|
| `Caffeine` | 手写 `ConcurrentHashMap` + 定时清理 | 需要自己处理淘汰、过期和并发语义，维护成本更高 |
| 演进 `CacheUtils` | 完全新建缓存框架 | 更整洁但对 brownfield 改造过重，Phase 1 成本不匹配 |
</standard_stack>

<architecture_patterns>
## Architecture Patterns

### System Architecture Diagram

```text
ShopController
    |
    v
ShopServiceImpl.queryById(id)
    |
    v
Layered cache facade
    |
    +--> Local cache hit? ------ yes --> return Shop
    |
    no
    |
    +--> Redis hit? ----------- yes --> write local cache --> return Shop
    |
    no / blank
    |
    +--> DB fallback ----------> encode result/null --> write Redis --> write local cache --> return
```

### Recommended Project Structure
```text
NoteFromVisit/src/main/java/com/sengang/
├── config/              # Caffeine bean/config
├── service/impl/        # ShopServiceImpl remains business entry
├── utils/               # CacheUtils evolves into layered facade or redis helper
└── cache/               # Optional new local cache wrapper for shop hot reads
```

### Pattern 1: Service As Business Entry, Cache Facade As Infrastructure
**What:** `ShopServiceImpl` 只表达“查询商铺详情”，缓存层选择和回源流程都交给缓存门面。
**When to use:** 当现有 service 已成为稳定业务入口，但缓存细节开始变复杂时。
**Example:**
```java
public Result queryById(Long id) {
    Shop shop = shopCacheFacade.getShopById(id, this::getById);
    return shop == null ? Result.fail("商铺不存在") : Result.ok(shop);
}
```

### Pattern 2: Local-First Read Through
**What:** 先查本地缓存，再查 Redis，最后查数据库，并在回填时同时补一二级缓存。
**When to use:** Phase 1 这种单一热点详情查询、读多写少的场景。
**Example:**
```java
Shop local = shopLocalCache.getIfPresent(id);
if (local != null) return local;
Shop redis = redisCacheReader.get(id);
if (redis != null) {
    shopLocalCache.put(id, redis);
    return redis;
}
Shop db = loader.apply(id);
// write redis + local
```

### Anti-Patterns to Avoid
- **继续把所有缓存分支写在 `ShopServiceImpl` 中：** 这样会让 service 同时承担业务入口、回源、TTL、锁和序列化职责。
- **让本地缓存保存秒杀库存这类写热点：** 这会把本地副本一致性问题带进高并发扣库存链路。
- **本阶段就把更新一致性全部做满：** 会模糊 Phase 1 与 Phase 2 的边界，增加计划复杂度。
</architecture_patterns>

<dont_hand_roll>
## Don't Hand-Roll

| Problem | Don't Build | Use Instead | Why |
|---------|-------------|-------------|-----|
| 进程内缓存容器 | 自己维护 `ConcurrentHashMap` + 过期线程 | `Caffeine` | Phase 1 已锁定选型，且可避免手写淘汰和过期细节 |
| 新的 Redis key 规范系统 | 大量新建 key 规则 | 复用 `CACHE_SHOP_KEY` / TTL 常量 | 当前代码已有商铺缓存 key 约定，扩展即可 |
| 复杂多场景统一缓存平台 | 一次性抽象通用缓存框架 | 先围绕 `shop queryById` 抽双层缓存门面 | 先做样板更符合 brownfield 渐进改造 |

**Key insight:** 当前阶段最重要的是把“读路径分层”做清晰，而不是为了抽象而抽象。
</dont_hand_roll>

<common_pitfalls>
## Common Pitfalls

### Pitfall 1: Redis 逻辑与本地缓存职责重叠
**What goes wrong:** 本地缓存、Redis 读写、空值缓存、逻辑过期都散在多个类里，后续难以扩展。
**Why it happens:** 在现有代码基础上直接打补丁，缺少统一入口。
**How to avoid:** 明确一个双层缓存门面，让 `ShopServiceImpl` 只调一个入口。
**Warning signs:** `ShopServiceImpl` 继续新增本地缓存判断、Redis 判断和回填代码。

### Pitfall 2: 空值缓存与逻辑过期语义混用
**What goes wrong:** `queryWithPassThrough()` 写空值，但非空回填直接走逻辑过期包装，语义容易混杂。
**Why it happens:** 当前 `queryWithPassThrough()` 在非空场景下调用 `setWithLogicExpire()`，不是简单 TTL 缓存。
**How to avoid:** 在 Phase 1 先明确“本地缓存 + Redis 普通缓存/空值缓存”的主链路边界，把逻辑过期深化留给 Phase 2。
**Warning signs:** Phase 1 的 plan 开始要求立即重做逻辑过期线程重建和一致性闭环。

### Pitfall 3: 本地缓存没有失效抽象
**What goes wrong:** 本地缓存读路径先跑起来，但后续 update 时没有统一清理接口，导致脏数据风险。
**Why it happens:** 只关注查询命中率，没有为更新链路预留扩展点。
**How to avoid:** Phase 1 至少要提供清理接口或 facade 方法，让 `updateShop()` 后续可挂接。
**Warning signs:** 本地缓存组件只有 `get`/`put`，没有任何 `evict` 或 `clear` 能力。
</common_pitfalls>

<code_examples>
## Code Examples

### Existing Query Entry
```java
public Result queryById(Long id) {
    Shop shop = cacheUtils.queryWithLogicalExpire(
        CACHE_SHOP_KEY, id, Shop.class, this::getById, CACHE_SHOP_TTL, TimeUnit.MINUTES
    );
    return shop == null ? Result.fail("商铺不存在") : Result.ok(shop);
}
```

### Existing Redis Utility Reuse Point
```java
public <T,ID> T queryWithPassThrough(
        String keyPrefix, ID id, Class<T> type,
        Function<ID,T> dbFallBack, Long time, TimeUnit unit) {
    String key = keyPrefix + id;
    String json = stringRedisTemplate.opsForValue().get(key);
    if (StrUtil.isNotBlank(json)) return JSONUtil.toBean(json, type);
    if (json != null) return null;
    T t = dbFallBack.apply(id);
    if (t == null) {
        stringRedisTemplate.opsForValue().set(key, "", RedisConstants.CACHE_NULL_TTL, TimeUnit.MINUTES);
    }
    setWithLogicExpire(key, t, time, unit);
    return t;
}
```

### Existing Update Hook
```java
public Result updateShop(Shop shop) {
    updateById(shop);
    stringRedisTemplate.delete(CACHE_SHOP_KEY + id);
    return Result.ok();
}
```
</code_examples>

<open_questions>
## Open Questions

- 一级缓存是否要对空值结果做短 TTL 缓存，还是只缓存真实 `Shop` 对象
- 双层缓存门面应命名为 `CacheUtils` 演进版还是新增 `ShopCacheFacade` / `ShopLocalCache`
- `Caffeine` 的容量和本地 TTL 是放在常量类还是独立配置类中更符合当前项目结构
</open_questions>

<recommendations>
## Implementation Recommendations

1. 新增 `Caffeine` 依赖，并通过 Spring Bean 暴露一个只服务商铺详情的本地缓存实例。
2. 将 `ShopServiceImpl.queryById()` 收口到一个统一双层缓存入口，避免 service 内继续堆叠缓存分支。
3. 保留并复用现有 Redis key 常量、JSON 编解码和 DB fallback 模式，避免 brownfield 大面积重写。
4. 在本阶段提供本地缓存失效接口，并让 `updateShop()` 至少具备未来挂接双层失效的清晰位置。
</recommendations>

---
*Phase: 01-cache-architecture-baseline*
*Research scope: local code patterns only — no external/web research*
