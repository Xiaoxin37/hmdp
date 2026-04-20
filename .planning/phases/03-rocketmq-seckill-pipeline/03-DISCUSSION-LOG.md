# Phase 3 Discussion Log

**Date:** 2026-04-20
**Phase:** 03-rocketmq-seckill-pipeline

## Session Summary

Discussed 4 gray areas for Phase 3 (RocketMQ Seckill Pipeline):
1. Lua 一人一单标记时机
2. Redis Stream 残留清理策略
3. RocketMQ 消费失败处理
4. 消息投递可靠性保障

---

## Q&A Record

### Area 1: Lua 一人一单标记时机

**Q1: 一人一单标记应该在哪个环节写入 Redis？**
Options:
- Lua 内标记（推荐） — Lua 预检通过时立即执行 sadd，原子防止并发穿透。消费失败时需要补偿移除标记。
- 消费端标记 — Lua 只做检查，标记在数据库事务成功后写入。允许预检窗口内的有限并发穿透，依赖数据库唯一约束兜底。

**Selected:** Lua 内标记（推荐）
**Decision:** D-01 — Lua 预检通过时立即执行 sadd，原子防止并发穿透。消费失败需补偿移除。

---

### Area 2: Redis Stream 残留清理策略

**Q2: 如何处理现有的 Redis Stream 消费代码？**
Options:
- 直接删除（推荐） — 删除 VoucherOrderHandler 内部类及相关 Stream 代码，保持代码库整洁。RocketMQ 已验证可用。
- 标记废弃保留 — 保留 Stream 代码但标记 @Deprecated，作为回退方案。增加代码维护负担。

**Selected:** 直接删除（推荐）
**Decision:** D-02 — 删除 VoucherOrderHandler 内部类及相关 Redis Stream 消费代码，不保留回退。

---

### Area 3: RocketMQ 消费失败处理

**Q3: RocketMQ 消息消费失败时如何处理？**
Options:
- 重试 + 死信（推荐） — 消费失败自动重试 3 次，仍失败则转入死信 Topic，后续人工或补偿处理。死信Topic 可配置告警。
- 立即死信 — 首次消费失败立即转入死信 Topic，不进行自动重试。简化处理但要求消费端逻辑必须幂等。
- 记录失败表 — 消费失败记录到数据库失败表，后续后台任务定时补偿。

**Selected:** 重试 + 死信（推荐）
**Decision:** D-03 — 消费失败自动重试 3 次，仍失败转入死信 Topic，支持告警。

---

### Area 4: 消息投递可靠性保障

**Q4: Lua 预检成功后，如何保证消息一定能投递到 RocketMQ？**
Options:
- 同步发送 + 重试（推荐） — Lua 预检通过后用同步发送 + 重试，发送失败记录日志，用户可重新发起秒杀。Lua 内已 sadd，不会重复通过预检，但需要补偿机制清理孤立标记。
- 事务消息 — 用 RocketMQ 事务消息保证 Lua 预检和消息投递的原子性，实现复杂度较高。
- 半消息 + 回查 — 用 RocketMQ 一半消息（Half Message）+ 本地事务回查，最严格的方案，但代码复杂度最高。

**Selected:** 半消息 + 回查
**Decision:** D-04 — 使用 RocketMQ 半消息机制，Lua 预检作为本地事务，RocketMQ 回查确保投递原子性。

---

### Derived Q5: 回查依据

**Q5: RocketMQ 事务消息回查时，如何判断本地事务（Lua 预检）是否成功？**
Options:
- Redis 标记（推荐） — Lua 预检成功后，在 Redis 中写入一个临时订单状态标记（如 seckill:order:{voucherId}:{userId}:pending），回查时检查该标记是否存在。
- 数据库 pending 记录 — 半消息发送前，先在数据库写入一条"待确认"订单记录（状态为 pending），回查时查询数据库。增加数据库写压力。

**Selected:** Redis 标记（推荐）
**Decision:** D-05 — Lua 预检成功后在 Redis 写入临时订单状态标记，供事务消息回查使用。

---

### Derived Q6-Q8: Implementation Details

**Q6: 订单 ID 应该在哪个环节生成？**
Options:
- Lua 前生成（当前） — 沿用当前方案，在 Lua 预检前通过 RedisIdWorker 生成订单ID，传递给 Lua 和后续流程。
- 消费端生成 — 在消费端落库时再生成订单ID，减少预检阶段的数据传递。

**Selected:** Lua 前生成（当前）
**Decision:** D-06 — 订单 ID 在 Lua 预检前通过 RedisIdWorker 生成。

**Q7: RocketMQ 消息消费失败后重试多少次？**
Options:
- 3 次（推荐） — 默认 3 次，间隔 1s、2s、4s 递增，之后转死信。
- 5 次 — 更多重试机会，延长异常恢复时间窗口。
- 自定义 — 根据具体业务场景由后续 planning 确定具体次数和间隔。

**Selected:** 3 次（推荐）
**Decision:** D-07 — 消费失败后重试 3 次，按指数递增间隔。

**Q8: 死信 Topic 中的消息如何处理？**
Options:
- 日志 + 告警（推荐） — 死信消息记录详细日志，并触发告警，人工介入处理。
- 入库补偿 — 死信消息写入数据库补偿表，后台任务定时重试处理。

**Selected:** 日志 + 告警（推荐）
**Decision:** D-08 — 死信消息记录详细日志并触发告警，人工介入。

---

### Derived Q9: 标记补偿

**Q9: 当 RocketMQ 半消息最终回查失败（3 次后），如何清理 Redis 中的一人一单标记？**
Options:
- 回查失败时补偿（推荐） — 按照 D-05 决策，半消息三次回查失败后，RocketMQ 会丢弃消息，需要在回查逻辑中返回 ROLLBACK 并触发 srem 补偿。
- TTL 自动过期 — 设置临时订单标记的 TTL（如 10 分钟），自动过期清理，不需要主动补偿。

**Selected:** 回查失败时补偿（推荐）
**Decision:** D-09 — 半消息回查失败时执行 srem 清理一人一单标记。

---

## Locked Decisions Summary

| ID | Decision |
|----|----------|
| D-01 | Lua 内一人一单标记（预检通过时 sadd），消费失败需补偿 srem |
| D-02 | 删除 Redis Stream 消费代码（VoucherOrderHandler），不保留回退 |
| D-03 | 消费失败：重试 3 次 + 死信 Topic + 告警 |
| D-04 | RocketMQ 半消息 + 本地事务回查，保证 Lua 与投递原子性 |
| D-05 | Redis 临时订单状态标记供回查判断 |
| D-06 | 订单 ID 在 Lua 预检前生成（沿用 RedisIdWorker） |
| D-07 | 重试次数：3 次，指数递增间隔 |
| D-08 | 死信处理：日志 + 告警，人工介入 |
| D-09 | 回查失败时执行 srem 补偿清理一人一单标记 |

---

*Discussion completed: 2026-04-20*