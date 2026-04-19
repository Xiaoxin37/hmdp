# Phase 2: Cache Resilience Hardening - Context

**Gathered:** 2026-04-19
**Status:** Ready for planning

<domain>
## Phase Boundary

本阶段只聚焦缓存韧性闭环：在已落地的 `本地缓存 -> Redis -> DB` 读取链路上，补齐逻辑过期、异步重建、双层失效一致性与可复用缓存工具层能力。范围不包含新业务能力扩展，也不进入秒杀主链路改造。

</domain>

<decisions>
## Implementation Decisions

### 逻辑过期与异步重建
- **D-01:** 热点 key 逻辑过期后，请求优先返回旧值（stale），后台执行异步重建。
- **D-02:** 异步重建任务采用 MQ 化方式触发与承载，不使用仅进程内线程池模型。
- **D-03:** 重建互斥锁采用 Redisson 锁并依赖 Watchdog 自动续期，替代短 TTL 简单锁。
- **D-04:** 重建失败时记录可观测日志并继续返回旧值，等待下一次重建触发。

### 更新一致性与双层失效
- **D-05:** 商户更新采用延迟双删策略：事务提交后立即删一次缓存，再延迟删一次。
- **D-06:** 本地缓存失效粒度按 `shopId` 精确失效，不做整库或大范围清空。
- **D-07:** 缓存失效动作仅在数据库事务成功提交后执行。
- **D-08:** 多实例本地缓存一致性通过 MQ 广播失效事件实现。

### 缓存工具层复用边界
- **D-09:** 本阶段将双层缓存 + 逻辑过期 + 重建抽象为通用缓存门面能力。
- **D-10:** API 采用 `CachePolicy + 统一执行器` 形态，而非继续堆叠业务特化方法。
- **D-11:** 抽象 `LocalCacheManager` 支撑多业务本地缓存，而不局限于 `ShopLocalCache`。
- **D-12:** 旧方法保留并标记 `deprecated`，采用渐进迁移策略切换到新门面。

### 验证与回归深度
- **D-13:** Phase 2 验证强度定为中等：单元测试 + 集成测试。
- **D-14:** 缓存击穿治理以嵌入式 Redis / 测试容器做真实读写验证，不仅依赖 mock 分支测试。
- **D-15:** 双层失效验证需覆盖 Redis 删除、本地缓存逐出、跨实例失效消息消费链路。
- **D-16:** MQ 广播失效失败路径纳入本阶段验证，至少覆盖重试、死信或失败告警路径。

### the agent's Discretion
- `CachePolicy` 的字段结构、默认值与扩展点由后续 research/planning 在不违背以上决策的前提下细化。
- 延迟双删的二次删除延迟时长、重试次数、退避策略由后续研究结合现网风险给出建议值。
- 测试容器具体选型（如 Testcontainers Redis/RocketMQ）与 CI 执行粒度由后续计划确定。

</decisions>

<canonical_refs>
## Canonical References

**Downstream agents MUST read these before planning or implementing.**

### 项目与阶段约束
- `.planning/PROJECT.md` — 本轮高并发改造目标、约束与范围边界
- `.planning/REQUIREMENTS.md` — Phase 2 对应需求 `CACH-04`、`CACH-05`、`CACH-06`
- `.planning/ROADMAP.md` — Phase 2 目标、成功标准与计划拆分
- `.planning/phases/01-cache-architecture-baseline/01-CONTEXT.md` — Phase 1 已锁定的缓存架构决策与演进边界

### 当前缓存实现基线
- `NoteFromVisit/src/main/java/com/sengang/utils/CacheUtils.java` — 现有分级缓存入口、逻辑过期与重建实现
- `NoteFromVisit/src/main/java/com/sengang/service/impl/ShopServiceImpl.java` — `queryById` 读路径与 `updateShop` 失效入口
- `NoteFromVisit/src/main/java/com/sengang/cache/ShopLocalCache.java` — 当前本地缓存组件边界
- `NoteFromVisit/src/main/java/com/sengang/config/LocalCacheConfig.java` — Caffeine 本地缓存配置
- `NoteFromVisit/src/main/java/com/sengang/utils/RedisConstants.java` — 缓存 key、TTL 与锁常量

### 当前验证基线
- `NoteFromVisit/src/test/java/com/sengang/cache/ShopCacheFacadeTest.java` — Phase 1 已有缓存回归样例，Phase 2 测试扩展起点

</canonical_refs>

<code_context>
## Existing Code Insights

### Reusable Assets
- `CacheUtils.queryShopByIdWithLayeredCache`：已有本地缓存优先 + Redis 回源 + DB 回退路径，可作为通用门面演进起点
- `ShopServiceImpl.updateShop`：已具备更新后 Redis 与本地缓存双删动作，可承接延迟双删策略
- `ShopLocalCache` + `LocalCacheConfig`：已有 Caffeine 落地能力，可抽象到 `LocalCacheManager`
- `ShopCacheFacadeTest`：已有本地命中、Redis 回填、空值缓存、TTL 抖动验证样例

### Established Patterns
- 业务入口在 Service 层，缓存细节下沉到工具/组件层，是当前代码主要风格
- 读写分离明显：查询链路走缓存门面，更新链路负责触发失效
- 目前逻辑过期与重建仍偏 Redis 工具方法级实现，尚未形成策略化抽象

### Integration Points
- `ShopController -> ShopServiceImpl.queryById`：逻辑过期读路径改造主入口
- `ShopServiceImpl.updateShop`：延迟双删与失效广播主入口
- 新增缓存门面与本地缓存管理器需要与现有 `CacheUtils`、`ShopLocalCache` 逐步兼容迁移

</code_context>

<specifics>
## Specific Ideas

- 逻辑过期读取优先“可用性”而非“强实时”：过期先回旧值，再异步重建。
- 重建与跨实例失效都明确选择 MQ 方案，强调集群一致性与可扩展性。
- 锁策略明确要求 Redisson + Watchdog，避免固定短租期导致重建并发失控。
- 验证层明确要求覆盖失败路径，而不仅验证 happy path。

</specifics>

<deferred>
## Deferred Ideas

None — discussion stayed within phase scope.

</deferred>

---

*Phase: 02-cache-resilience-hardening*
*Context gathered: 2026-04-19*
