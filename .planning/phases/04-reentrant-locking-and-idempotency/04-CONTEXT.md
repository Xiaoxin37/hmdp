# Phase 4: Reentrant Locking and Idempotency - Context

**Gathered:** 2026-04-20
**Status:** Ready for planning

<domain>
## Phase Boundary

本阶段只聚焦 Redisson 可重入锁深化与幂等保护：让 `handleVoucherOrder()` 的 userId 锁真正承担可重入、Watchdog 续期和异常安全释放职责，同时为 RocketMQ 消费端补齐幂等保护层。范围不包含吞吐验证（Phase 5）或缓存架构调整（Phase 1-2）。

</domain>

<decisions>
## Implementation Decisions

### 可重入锁的调用结构
- **D-01:** 方法拆分层次 — 将 `createVoucherOrder()` 拆分为 `checkOneOrder()` + `deductStockAndSave()`。
- **D-02:** `handleVoucherOrder()` 和 `checkOneOrder()` 都需要获取 userId 锁，形成可重入调用链。
- **D-03:** Redisson 锁本身支持同一线程可重入，拆分后的方法调用将验证此特性。

### Watchdog 续期与租期策略
- **D-04:** 使用 `tryLock(0, -1, TimeUnit.SECONDS)` 启用 Watchdog 自动续期（默认 30s 续一次）。
- **D-05:** finally 块中无条件释放锁，正常返回和异常都确保解锁。
- **D-06:** Watchdog 续期时需确保 finally 不在事务提交前执行，避免竞态。

### MQ 消费幂等保护层
- **D-07:** Redis + DB 双层幂等 — 消费端先查 Redis 标记（Lua sadd 已写入）或 DB 唯一索引，重复消息直接跳过。
- **D-08:** DB 层幂等使用 `(voucher_id, user_id)` 联合唯一索引，catch `DuplicateKeyException` 跳过。
- **D-09:** 重复消息、消息重试和补偿链路都通过幂等保护避免重复订单或超卖。

### 锁模板与统一入口
- **D-10:** 抽取 `LockTemplate` 工具类，封装 getLock + tryLock + finally unlock 模式。
- **D-11:** 业务代码只调用 `lockTemplate.executeWithLock(lockKey, task)`，新入口无法绕过并发保护。

### Claude's Discretion
- `LockTemplate` 的具体实现细节、锁粒度扩展点和 Watchdog 续期间隔由后续 research/planning 在不违背以上决策的前提下细化。
- DB 联合唯一索引的创建时机和 DDL 语句由后续 planning 设计。
- Lua 脚本中一人一单 sadd 标记与幂等层的关系（是否冗余）由后续研究评估。

</decisions>

<canonical_refs>
## Canonical References

**Downstream agents MUST read these before planning or implementing.**

### 项目与阶段约束
- `.planning/PROJECT.md` — 本轮高并发改造目标、约束与范围边界
- `.planning/REQUIREMENTS.md` — Phase 4 对应需求 `SECK-04`、`LOCK-01`、`LOCK-02`、`LOCK-03`、`LOCK-04`、`LOCK-05`
- `.planning/ROADMAP.md` — Phase 4 目标、成功标准与计划拆分
- `.planning/phases/01-cache-architecture-baseline/01-CONTEXT.md` — Phase 1 缓存架构基线决策
- `.planning/phases/02-cache-resilience-hardening/02-CONTEXT.md` — Phase 2 缓存韧性决策，含 Redisson 使用约定
- `.planning/phases/03-rocketmq-seckill-pipeline/03-CONTEXT.md` — Phase 3 秒杀链路决策，含半消息机制和补偿链路

### 当前秒杀实现基线
- `NoteFromVisit/src/main/java/com/sengang/service/impl/VoucherOrderServiceImpl.java` — 秒杀入口、消费端锁获取与事务落库
- `NoteFromVisit/src/main/java/com/sengang/listener/SeckillOrderConsumer.java` — RocketMQ 消费者入口与重试配置
- `NoteFromVisit/src/main/java/com/sengang/listener/SeckillOrderTransactionListener.java` — 半消息监听器，Lua 预检与临时标记写入
- `NoteFromVisit/src/main/resources/seckill.lua` — Lua 预检脚本，一人一单 sadd 实现
- `NoteFromVisit/src/main/java/com/sengang/utils/RedisConstants.java` — Redis key 常量与 TTL 定义
- `NoteFromVisit/src/main/java/com/sengang/config/RedisConfig.java` — Redisson 客户端配置

### 基础设施配置
- `NoteFromVisit/src/main/resources/application.yaml` — RocketMQ name-server 配置与 Redis 连接
- `NoteFromVisit/pom.xml` — RocketMQ Spring Boot Starter 与 Redisson 依赖

</canonical_refs>

<code_context>
## Existing Code Insights

### Reusable Assets
- `RedisConfig.redissonClient()`：已配置的 Redisson 客户端，可直接用于 LockTemplate
- `SECKILL_PENDING_KEY_PREFIX`、`SECKILL_ORDER_KEY_PREFIX`：已有 Redis key 常量定义，可复用
- `SeckillOrderTransactionListener`：已有半消息回查机制与 srem 补偿实现，可参考锁释放策略

### Established Patterns
- 当前消费端锁模式：`redissonClient.getLock("lock:order:" + userId)` + `lock.tryLock()` + `finally { lock.unlock() }`
- 事务内自注入调用：`self.createVoucherOrder(voucherOrder)` 保持 @Transactional AOP 代理生效
- RocketMQ 消费者配置：`maxReconsumeTimes = 3` 已配置 3 次自动重试

### Integration Points
- `VoucherOrderServiceImpl.handleVoucherOrder()`：需从直接锁调用改为 LockTemplate 封装，并实现可重入场景
- `VoucherOrderServiceImpl.createVoucherOrder()`：需拆分为 checkOneOrder + deductStockAndSave，支持可重入调用
- `SeckillOrderConsumer.on`Message()`：消费入口保持不变，但内部调用将适配 LockTemplate
- `tb_voucher_order` 表：需为 (voucher_id, user_id) 添加联合唯一索引

</code_context>

<specifics>
## Specific Ideas

- 方法拆分后，checkOneOrder 和 deductStockAndSave 都在事务内执行，锁的可重入特性将确保同一用户的并发订单串行处理
- Watchdog 自动续期模式下，finally 释放锁时需注意事务未提交前的锁提前释放风险
- DB 联合唯一索引需要评估现有数据是否有重复，如有需先清理或处理异常

</specifics>

<deferred>
## Deferred Ideas

None — discussion stayed within phase scope.

</deferred>

---

*Phase: 04-reentrant-locking-and-idempotency*
*Context gathered: 2026-04-20*