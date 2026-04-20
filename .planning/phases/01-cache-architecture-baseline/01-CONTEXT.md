# Phase 1: Cache Architecture Baseline - Context

**Gathered:** 2026-04-19
**Status:** Ready for planning

<domain>
## Phase Boundary

本阶段只聚焦高频商户详情查询的缓存主链路重构，目标是在现有 `NoteFromVisit` 模块中建立清晰的分级缓存架构基础：以 `shop queryById` 为首个落地点，引入本地缓存层，并把查询路径统一收口为 `本地缓存 -> Redis -> 数据库`。本阶段不要求完成全部更新失效闭环，但必须为后续 Phase 2 的双层失效与逻辑过期治理预埋统一接口和结构。

</domain>

<decisions>
## Implementation Decisions

### 本地缓存技术选型
- **D-01:** Phase 1 使用 `Caffeine` 作为本地缓存实现，不使用自定义 `ConcurrentHashMap` 方案。
- **D-02:** 本地缓存要作为正式架构层，而不是临时优化代码；后续 phases 继续沿用这条技术路线。

### 查询链路边界
- **D-03:** 商户热点查询统一固定为 `本地缓存 -> Redis -> 数据库` 的读取顺序。
- **D-04:** 查询主链路要尽量收口到统一缓存工具层或统一缓存门面中，而不是继续把缓存判断散落在 `ShopServiceImpl` 里。
- **D-05:** `ShopServiceImpl` 应保留业务语义入口，但缓存细节由抽象后的工具层负责承接。

### Phase 1 覆盖范围
- **D-06:** Phase 1 只覆盖 `shop queryById` 这个热点详情查询入口，作为分级缓存架构的首个标准样板，不扩展到其他商户查询或非商户业务。
- **D-07:** 秒杀库存虽然也是热点数据，但它属于高并发写场景，不纳入本阶段的本地分级缓存范围；库存一致性与扣减原子性留给后续秒杀阶段处理。
- **D-08:** 当前 phase 的目标是把一条典型“读多写少”的热点查询路径做稳、做清晰、做可复用，而不是一次性铺开全部热点场景。

### 失效与后续演进边界
- **D-09:** Phase 1 需要预埋统一的本地缓存失效接口或失效抽象，但不强求在本阶段完成完整的双层失效闭环。
- **D-10:** 本地缓存与 Redis 双层失效、更新一致性、逻辑过期重建等完整治理留到 Phase 2 深化实现。

### the agent's Discretion
- 本地缓存 key 结构、容量上限、过期细节和序列化边界由后续 research/planning 决定
- 统一缓存工具层是扩展现有 `CacheUtils` 还是新增缓存门面类，由后续研究代码模式后决定
- 是否需要把空值缓存结果也短暂映射到本地缓存，由后续 research 评估后决定

</decisions>

<specifics>
## Specific Ideas

- 这轮改造的目标不是“给现有方法补一层 if 判断”，而是明确形成一条可以复用的分级缓存主链路。
- 用户明确希望先把 `shop queryById` 做成标准样板，再在后续 phases 扩展到更完整的缓存治理。
- 用户明确确认：Phase 1 不纳入秒杀库存这一类高并发写热点，避免把查询缓存架构和秒杀扣库存治理混在一起。
- Phase 1 和 Phase 2 的分界要清楚：本阶段做架构基线与统一入口，下一阶段做逻辑过期、双层失效和一致性闭环。

</specifics>

<canonical_refs>
## Canonical References

**Downstream agents MUST read these before planning or implementing.**

### Project scope
- `.planning/PROJECT.md` — 本轮 brownfield 高并发改造的整体目标、约束和核心价值
- `.planning/REQUIREMENTS.md` — `CACH-01` 到 `CACH-03` 的 phase 级需求定义
- `.planning/ROADMAP.md` — Phase 1 的目标、成功标准和计划边界

### Current cache implementation
- `NoteFromVisit/src/main/java/com/sengang/service/impl/ShopServiceImpl.java` — 当前商户详情查询、更新删缓存和旧缓存方案调用点
- `NoteFromVisit/src/main/java/com/sengang/utils/CacheUtils.java` — 当前 Redis 缓存工具层实现，含穿透与逻辑过期雏形
- `NoteFromVisit/src/main/java/com/sengang/utils/RedisConstants.java` — 现有商户缓存 key 和 TTL 常量定义

</canonical_refs>

<code_context>
## Existing Code Insights

### Reusable Assets
- `CacheUtils`：已经具备 `queryWithPassThrough` 与 `queryWithLogicalExpire` 两类通用方法，可作为统一缓存门面的改造起点
- `ShopServiceImpl.queryById`：已经是商户详情热点查询的唯一明确业务入口，适合作为分级缓存首个接入点
- `RedisConstants`：已有 `CACHE_SHOP_KEY`、`CACHE_SHOP_TTL`、`CACHE_NULL_TTL` 等常量，可直接复用并扩展

### Established Patterns
- 当前项目倾向于使用工具类封装 Redis 访问，再由 Service 层调用，这意味着 Phase 1 更适合“强化抽象层”而不是在 Service 中堆更多缓存判断
- 商户更新当前采用“先改 DB、再删 Redis 缓存”的模式，说明后续双层失效应延续明确的一致性策略，而不是引入隐式刷新
- 当前 `CacheUtils` 的逻辑过期与空值缓存都只覆盖 Redis 层，没有本地缓存层，也没有统一的失效抽象

### Integration Points
- `ShopController -> ShopServiceImpl.queryById` 是本阶段的主要读路径接入点
- `ShopServiceImpl.updateShop` 是后续本地缓存失效接口需要对接的主要更新入口
- `CacheUtils` 与未来新增的本地缓存组件之间需要明确职责边界，避免 Redis 逻辑和本地缓存逻辑互相渗透

</code_context>

<deferred>
## Deferred Ideas

- 将分级缓存扩展到更多商户查询接口 — 延后到后续 phase 决定
- 双层缓存失效闭环、逻辑过期重建和更新一致性增强 — 已明确留给 Phase 2
- 分级缓存预热、批量刷新和更系统的命中率观测 — 属于后续能力增强

</deferred>

---
*Phase: 01-cache-architecture-baseline*
*Context gathered: 2026-04-19*
