# Phase 5: Verification and Throughput Proof - Context

**Gathered:** 2026-04-21
**Status:** Ready for planning

<domain>
## Phase Boundary

用测试、日志和基线验证 Phase 1-4 的缓存治理与秒杀链路改造是否达成预期目标。Phase 5 不负责引入新能力，只负责验证已有改造的真实效果。

</domain>

<decisions>
## Implementation Decisions

### 测试覆盖策略
- **T-01:** 缓存击穿/穿透/雪崩三个场景用集成测试（Testcontainers）验证，模拟真实 Redis/MySQL 行为，不用 Mock
- **T-02:** 端到端秒杀流程需要集成测试覆盖：Lua 预检 → MQ 投递 → 消费端落库 → 幂等保护完整链路
- **T-03:** 现有 14 个测试文件不再修改，新增测试文件按场景拆分（击穿、穿透、雪崩、端到端秒杀各一个）

### 日志设计
- **T-04:** 关键节点（锁获取/释放、幂等命中、MQ 消费、库存扣减）打 INFO 日志，包含 userId、voucherId 等业务标识
- **T-05:** DEBUG 级别保留详细参数和返回值，方便本地调试
- **T-06:** 正常流程静默不输出 WARN/ERROR，仅在异常场景（锁超时、消费失败、幂等冲突）打 WARN/ERROR

### 吞吐验证方式
- **T-07:** 用真实压测对比同步 vs 异步两种模式下的 QPS/响应时间/成功率
- **T-08:** 压测工具用代码级 benchmark（Java 代码模拟并发请求）或 JMeter，需要 Docker 和本地 RocketMQ 环境
- **T-09:** 产出物：对比数据表格，说明异步削峰带来的吞吐收益

### 回归验证
- **T-10:** 逐条核对 ROADMAP.md 中 Phase 1-4 的全部 15 条 success criteria
- **T-11:** 每条标准对应一个验证结论（已通过/部分通过/未通过），标注验证方式（测试通过、代码审查、人工验证）
- **T-12:** 产出回归验证报告，汇总所有标准的达成状态

### Claude's Discretion
- 压测脚本的具体实现方式（JMeter vs Java benchmark）
- 集成测试中 Testcontainers 的配置细节
- 回归验证报告的具体格式
- 新增测试文件的具体命名

</decisions>

<canonical_refs>
## Canonical References

**Downstream agents MUST read these before planning or implementing.**

### 项目约束与阶段目标
- `.planning/PROJECT.md` — 高并发改造目标、约束与范围边界
- `.planning/REQUIREMENTS.md` — Phase 5 对应需求 `SECK-05`、`RELI-01`、`RELI-02`
- `.planning/ROADMAP.md` — Phase 5 目标、成功标准与计划拆分；Phase 1-4 全部 success criteria 用于回归验证

### 前置阶段上下文
- `.planning/phases/01-cache-architecture-baseline/01-CONTEXT.md` — Phase 1 决策，缓存分级架构基线
- `.planning/phases/02-cache-resilience-hardening/02-CONTEXT.md` — Phase 2 决策，逻辑过期、延迟双删、MQ 广播
- `.planning/phases/03-rocketmq-seckill-pipeline/03-CONTEXT.md` — Phase 3 决策，RocketMQ 异步链路
- `.planning/phases/04-reentrant-locking-and-idempotency/04-CONTEXT.md` — Phase 4 决策，可重入锁、Watchdog、双层幂等

</canonical_refs>

<specifics>
## Specific Ideas

- Phase 1-3 已经通过了测试验证，Phase 4 尚未执行，需要先完成 Phase 4 再进入 Phase 5 验证
- 当前项目已具备 Testcontainers 集成测试基础设施（LocalRedisIntegrationTest、CacheRebuildIntegrationTest 等）
- 吞吐压测需要依赖 Phase 4 完成后才能进行（需要真实的 RocketMQ + Redisson 锁链路）

</specifics>

<code_context>
## Existing Code Insights

### 可复用资产
- `LocalRedisIntegrationTest` — 已有 Testcontainers Redis 集成测试模式，可直接复用
- `CacheRebuildIntegrationTest` — 已有缓存重建集成测试模式，可作为缓存场景验证的参考
- `SeckillIdempotencyTest` — 已有幂等测试模式
- `WatchdogRenewalTest` — 已有 Watchdog 续期测试模式
- `LockTemplateTest` — 已有锁模板单元测试

### 已建立模式
- Phase 1-3 的测试均通过 `mvn -q test` 验证，Phase 5 新增测试也应遵循此验证流程
- 集成测试使用 `@Testcontainers` 注解，Docker 不可用时自动跳过

### 集成点
- 新增缓存场景测试需要与现有 `CacheFacade`、`ShopCacheFacade` 交互
- 端到端秒杀测试需要与 `VoucherOrderServiceImpl`、`SeckillOrderConsumer`、`SeckillOrderTransactionListener` 交互
- 吞吐验证需要修改或包装现有秒杀入口以支持同步/异步两种模式

</code_context>

<deferred>
## Deferred Ideas

- 日志聚合平台（ELK/Loki）接入 — 超出当前验证范围，属于运维基础设施
- 实时监控面板（Grafana）— 超出当前验证范围
- 前端秒杀按钮防抖优化 — 前端改版，明确在 Out of Scope 中

</deferred>

---

*Phase: 05-verification-and-throughput-proof*
*Context gathered: 2026-04-21*
