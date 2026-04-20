# Phase 3: RocketMQ Seckill Pipeline - Context

**Gathered:** 2026-04-20
**Status:** Ready for planning

<domain>
## Phase Boundary

本阶段只聚焦秒杀消息链路重构：将当前 RabbitMQ + Redis Stream 混用链路统一迁移到 RocketMQ，补全 Lua 脚本中的一人一单原子标记，并建立可靠的消息投递与消费机制。范围不包含 Redisson 可重入锁深化（Phase 4）或吞吐验证（Phase 5）。

</domain>

<decisions>
## Implementation Decisions

### Lua 一人一单原子处理
- **D-01:** Lua 预检通过时立即执行 `sadd` 将 userId 写入 Redis set，原子防止并发穿透。消费失败时需通过补偿机制移除标记。
- **D-02:** 删除 `VoucherOrderHandler` 内部类及相关 Redis Stream 消费代码，不保留回退方案。RocketMQ 已验证可用于缓存重建，秒杀链路同样迁移到 RocketMQ。

### RocketMQ 事务消息机制
- **D-04:** 使用 RocketMQ 半消息（Half Message）+ 本地事务回查机制，保证 Lua 预检与消息投递的原子性。Lua 预检作为本地事务执行。
- **D-05:** Lua 预检成功后在 Redis 写入临时订单状态标记（如 `seckill:order:{voucherId}:{userId}:pending`），供 RocketMQ 事务消息回查判断本地事务状态。
- **D-09:** 半消息回查失败（3 次后）时执行 `srem` 清理一人一单标记，防止用户被"错误标记"为已购买。

### 消费失败与重试策略
- **D-03:** 消费失败自动重试 3 次，按指数递增间隔（1s、2s、4s），仍失败则转入死信 Topic。
- **D-08:** 死信 Topic 消息记录详细日志并触发告警，人工介入处理。不自动补偿。

### 订单 ID 生成
- **D-06:** 订单 ID 在 Lua 预检前通过 `RedisIdWorker` 生成，传递给 Lua 脚本和后续消息流程。沿用当前方案。

### Claude's Discretion
- RocketMQ Topic、Consumer Group、Tag 的具体命名由后续 research/planning 在不违背以上决策的前提下细化。
- 临时订单状态标记的 key 结构、TTL 和清理策略由后续 research 确定。
- 半消息事务监听器（TransactionMQProducer）的具体实现细节由后续 planning 设计。
- RabbitMQ 依赖和配置的移除时机由后续 planning 决定（是否在 Phase 3 完全移除或先标记 deprecated）。

</decisions>

<canonical_refs>
## Canonical References

**Downstream agents MUST read these before planning or implementing.**

### 项目与阶段约束
- `.planning/PROJECT.md` — 本轮高并发改造目标、约束与范围边界
- `.planning/REQUIREMENTS.md` — Phase 3 对应需求 `SECK-01`、`SECK-02`、`SECK-03`、`RELI-03`
- `.planning/ROADMAP.md` — Phase 3 目标、成功标准与计划拆分
- `.planning/phases/01-cache-architecture-baseline/01-CONTEXT.md` — Phase 1 缓存架构基线决策
- `.planning/phases/02-cache-resilience-hardening/02-CONTEXT.md` — Phase 2 缓存韧性决策，含 RocketMQ 基础设施和 Redisson 使用约定

### 当前秒杀实现基线
- `NoteFromVisit/src/main/java/com/sengang/service/impl/VoucherOrderServiceImpl.java` — 秒杀入口、RabbitMQ 投递、Redis Stream 消费、订单落库全链路
- `NoteFromVisit/src/main/resources/seckill.lua` — Lua 预检脚本，一人一单 sadd 被注释
- `NoteFromVisit/src/main/java/com/sengang/listener/seckillVoucherListener.java` — 当前 RabbitMQ 消费监听器
- `NoteFromVisit/src/main/java/com/sengang/utils/RabbitMqHelper.java` — RabbitMQ 发送工具类（将被 RocketMQ 替换）
- `NoteFromVisit/src/main/java/com/sengang/utils/MqConstants.java` — MQ Topic/Queue 常量定义
- `NoteFromVisit/src/main/java/com/sengang/utils/RedisIdWorker.java` — 订单 ID 生成器
- `NoteFromVisit/src/main/java/com/sengang/utils/RedisConstants.java` — Redis key 常量定义

### 基础设施配置
- `NoteFromVisit/src/main/resources/application.yaml` — RocketMQ name-server 已配置，RabbitMQ 配置待移除
- `NoteFromVisit/pom.xml` — RocketMQ Spring Boot Starter (v2.2.3) 已引入，RabbitMQ 依赖待处理

</canonical_refs>

<code_context>
## Existing Code Insights

### Reusable Assets
- `MqConstants`：已有 RocketMQ Topic 命名规范（缓存重建/失效），秒杀 Topic 可沿用相同命名风格
- `RedisIdWorker`：已稳定运行的订单 ID 生成器，直接复用
- `SECKILL_SCRIPT`（Lua 脚本加载）：已有 DefaultRedisScript 初始化逻辑，只需修改 Lua 脚本内容
- RocketMQ Producer 基础设施：Phase 2 已配置 `cache-producer-group`，秒杀可复用或新建 Producer Group

### Established Patterns
- 当前秒杀链路：`seckillVoucher()` → Lua 预检 → 消息投递 → 消费端 `handleVoucherOrder()` → `createVoucherOrder()` 落库
- 消费端锁模式：`redissonClient.getLock("lock:order:" + userId)` + `tryLock()` — 此模式将在 Phase 4 深化为可重入
- Phase 2 已建立 RocketMQ 消息发送与消费的标准模式（CacheRebuildListener、CacheInvalidateListener），秒杀可参照

### Integration Points
- `VoucherOrderServiceImpl.seckillVoucher()`：秒杀请求入口，需改为使用 RocketMQ 半消息投递
- `seckillVoucherListener`：需从 RabbitMQ 监听器迁移为 RocketMQ 消费者
- `VoucherOrderServiceImpl.VoucherOrderHandler`：Redis Stream 消费逻辑，需删除
- `VoucherOrderServiceImpl.handleVoucherOrder()`：消费端入口，保持但需适配幂等（Phase 4 深化）

</code_context>

<specifics>
## Specific Ideas

- 半消息机制意味着 Lua 预检将作为本地事务执行，RocketMQ 事务监听器负责执行 Lua + 返回事务状态
- Lua 内 sadd 后，如果半消息最终 ROLLBACK，必须补偿 srem，否则用户无法重新购买
- Redis 临时订单状态标记需要设置合理 TTL，防止回查机制本身不可用时标记永远残留
- 当前 RabbitMQ 依赖为 `provided` scope，移除影响相对可控

</specifics>

<deferred>
## Deferred Ideas

None — discussion stayed within phase scope.

</deferred>

---

*Phase: 03-rocketmq-seckill-pipeline*
*Context gathered: 2026-04-20*
