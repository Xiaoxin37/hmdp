# Phase 4: Reentrant Locking and Idempotency - Discussion Log

> **Audit trail only.** Do not use as input to planning, research, or execution agents.
> Decisions are captured in CONTEXT.md — this log preserves the alternatives considered.

**Date:** 2026-04-20
**Phase:** 04-Reentrant Locking and Idempotency
**Areas discussed:** 可重入锁的调用结构, Watchdog 续期与租期策略, MQ 消费幂等保护层, 锁模板与统一入口

---

## 可重入锁的调用结构

| Option | Description | Selected |
|--------|-------------|----------|
| 方法拆分层次（推荐） | 将 createVoucherOrder 拆分为 checkOneOrder + deductStockAndSave，handleVoucherOrder 和 checkOneOrder 都需要 userId 锁，形成可重入调用链 | ✓ |
| 事务内嵌套调用 | 在 createVoucherOrder 事务内调用其他服务方法（如积分服务、通知服务），这些方法也需要 userId 锁来保证同一用户操作串行化 | |
| 跨业务链路复用 | 补偿任务、管理员操作等入口也需要 userId 锁，与秒杀消费端共用同一把锁，触发跨入口可重入 | |
| 保持现状 + 说明 | 保持当前单层调用结构，但用文档或注释说明 Redisson 锁本身支持可重入，当前场景暂不需要可重入调用 | |

**User's choice:** 方法拆分层次（推荐）
**Notes:** 将 `createVoucherOrder()` 拆分为 `checkOneOrder()` + `deductStockAndSave()`，`handleVoucherOrder()` 和 `checkOneOrder()` 都需要获取 userId 锁，形成可重入调用链。

---

## Watchdog 续期与租期策略

| Option | Description | Selected |
|--------|-------------|----------|
| Watchdog 自动续期（推荐） | 使用 tryLock(0, -1, TimeUnit.SECONDS) 或 tryLock(-1) ，不等待立即返回，leaseTime=-1 启用 Watchdog 自动续期（默认 30s 续一次） | ✓ |
| 固定租期 30s 无续期 | 保持当前 tryLock() 无参调用，默认 30s 租期但无续期，适合业务处理时间明确小于 30s 的场景 | |
| 显式租期 + 手动控制 | 使用 tryLock(waitTime, leaseTime, TimeUnit) 设置显式租期（如 60s），但不启用 Watchdog，需自行确保处理时间在租期内 | |

**User's choice:** Watchdog 自动续期（推荐）
**Notes:** 使用 `tryLock(0, -1, TimeUnit.SECONDS)` 启用 Watchdog 自动续期。finally 块中无条件释放锁。

---

## MQ 消费幂等保护层

| Option | Description | Selected |
|--------|-------------|----------|
| Redis + DB 双层幂等（推荐） | 在消费端先查 Redis 标记（Lua sadd 已写入）或 DB 唯一索引（voucher_id + user_id 联合唯一索引），重复消息直接跳过 | ✓ |
| 消费端去重表 | 建立独立的消费去重表（如 mq_consume_log），按消息 ID 去重，在消费处理前插入记录，已存在则跳过 | |
| 仅仅 DB 唯一索引兜底 | 仅在 DB 层依赖 voucher_id + user_id 唯一索引做幂等，重复插入时 DB 拒绝，消费端 catch 重复异常即可 | |

**User's choice:** Redis + DB 双层幂等（推荐）

---

## DB 层幂等如何实现？

| Option | Description | Selected |
|--------|-------------|----------|
| 联合唯一索引（推荐） | 在 tb_voucher_order 表上为 (voucher_id, user_id) 创建联合唯一索引，重复插入时 DB 拒绝，消费端 catch DuplicateKeyException 跳过 | ✓ |
| 保持 count 查询 | 不修改表结构，保持当前 count 查询方式，但效率较低且无法完全避免并发插入竞态 | |

**User's choice:** 联合唯一索引（推荐）
**Notes:** DB 层幂等使用 `(voucher_id, user_id)` 联合唯一索引，catch `DuplicateKeyException` 跳过。

---

## 锁模板与统一入口

| Option | Description | Selected |
|--------|-------------|----------|
| LockTemplate 封装（推荐） | 抽取 LockTemplate 工具类，封装 getLock + tryLock + finally unlock 模式，业务代码只调用 lockTemplate.executeWithLock(lockKey, task)。新入口无法绕过并发保护 | ✓ |
| 保持直接调用 | 保持当前直接 getLock + tryLock 模式，但通过文档约定统一写法，不引入额外抽象层 | |
| 注解式声明锁 | 用 AOP + 自定义注解（如 @DistributedLock(key = "'order:' + #userId")）实现声明式锁，更简洁但有 AOP 陷阱（如 this 调用失效） | |

**User's choice:** LockTemplate 封装（推荐）
**Notes:** 抽取 `LockTemplate` 工具类封装锁获取/释放模式。业务代码只调用 `lockTemplate.executeWithLock(lockKey, task)`。

---

## Claude's Discretion

None

---

## Deferred Ideas

None

---