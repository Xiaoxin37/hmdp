# Phase 2: Cache Resilience Hardening - Discussion Log

> **Audit trail only.** Do not use as input to planning, research, or execution agents.
> Decisions are captured in CONTEXT.md — this log preserves the alternatives considered.

**Date:** 2026-04-19T09:12:00Z
**Phase:** 02-cache-resilience-hardening
**Areas discussed:** 逻辑过期与异步重建, 更新后一致性与双层失效, 缓存工具层复用边界, 验证与回归覆盖深度

---

## 逻辑过期与异步重建

| Option | Description | Selected |
|--------|-------------|----------|
| Q1-A | 先返回旧值（stale），后台异步重建 | ✓ |
| Q1-B | 阻塞等待重建后返回新值 | |
| Q1-C | 按场景区分 stale / blocking | |
| Q1-D | 自定义 | |
| Q2-A | 仅拿到锁的请求触发线程池重建 | |
| Q2-B | 固定线程池 + 限流队列 | |
| Q2-C | MQ 化重建任务 | ✓ |
| Q2-D | 自定义 | |
| Q3-A | 秒级固定 TTL + finally 释放 | |
| Q3-B | Redisson 锁 + Watchdog | ✓ |
| Q3-C | 保留简单锁只调大 TTL | |
| Q3-D | 自定义 | |
| Q4-A | 失败记录日志，继续返回旧值 | ✓ |
| Q4-B | 失败后短暂熔断重建 | |
| Q4-C | 失败直接删缓存强制回源 | |
| Q4-D | 自定义 | |

**User's choice:** `Q1-A Q2-C Q3-B Q4-A`
**Notes:** 选择高可用读路径（stale-first）与更可扩展的重建调度和锁续期机制。

---

## 更新后一致性与双层失效

| Option | Description | Selected |
|--------|-------------|----------|
| Q1-A | 事务后删除 Redis + 本地缓存 | |
| Q1-B | 延迟双删 | ✓ |
| Q1-C | 写回 Redis 新值再失效本地缓存 | |
| Q1-D | 自定义 | |
| Q2-A | 按 `shopId` 精确失效本地缓存 | ✓ |
| Q2-B | 按类型批量失效 | |
| Q2-C | 清空本地缓存 | |
| Q2-D | 自定义 | |
| Q3-A | 仅 DB 成功提交后执行失效 | ✓ |
| Q3-B | 先删缓存再更新 DB | |
| Q3-C | 成败都删缓存兜底 | |
| Q3-D | 自定义 | |
| Q4-A | 先不做跨实例广播，依赖 TTL | |
| Q4-B | Redis Pub/Sub 广播 | |
| Q4-C | MQ 广播失效事件 | ✓ |
| Q4-D | 自定义 | |

**User's choice:** `Q1-B Q2-A Q3-A Q4-C`
**Notes:** 选择提交后延迟双删 + MQ 广播，强调集群一致性与可恢复性。

---

## 缓存工具层复用边界

| Option | Description | Selected |
|--------|-------------|----------|
| Q1-A | 抽成通用缓存门面 | ✓ |
| Q1-B | 仅 Shop 内演进，后续再泛化 | |
| Q1-C | 折中：抽骨架先接 Shop | |
| Q1-D | 自定义 | |
| Q2-A | 泛型方法参数化 API | |
| Q2-B | `CachePolicy` + 统一执行器 | ✓ |
| Q2-C | 多个业务专用方法并存 | |
| Q2-D | 自定义 | |
| Q3-A | `ShopLocalCache` 保持专用 | |
| Q3-B | 抽象 `LocalCacheManager` | ✓ |
| Q3-C | 回退为仅 Redis | |
| Q3-D | 自定义 | |
| Q4-A | 旧入口 `deprecated` 渐进迁移 | ✓ |
| Q4-B | Phase 2 一次性删除旧入口 | |
| Q4-C | 旧入口长期保留不迁移 | |
| Q4-D | 自定义 | |

**User's choice:** `Q1-A Q2-B Q3-B Q4-A`
**Notes:** 选择“先抽象、再渐进替换”的低风险演进路线。

---

## 验证与回归覆盖深度

| Option | Description | Selected |
|--------|-------------|----------|
| Q1-A | 最小回归（关键单测） | |
| Q1-B | 单测 + 集成测试 | ✓ |
| Q1-C | 单测 + 集成 + 并发压测 | |
| Q1-D | 自定义 | |
| Q2-A | Mock 单测验证逻辑过期分支 | |
| Q2-B | 嵌入式 Redis/容器真实读写验证 | ✓ |
| Q2-C | 仅人工联调 | |
| Q2-D | 自定义 | |
| Q3-A | 只验证 Redis 删除 | |
| Q3-B | 只验证本地逐出 | |
| Q3-C | 两层 + 跨实例失效消费链路全验证 | ✓ |
| Q3-D | 自定义 | |
| Q4-A | 纳入失败路径验证（重试/死信/告警） | ✓ |
| Q4-B | 失败路径后续再做 | |
| Q4-C | 仅打日志 | |
| Q4-D | 自定义 | |

**User's choice:** `Q1-B Q2-B Q3-C Q4-A`
**Notes:** 明确要求验证“真实环境行为 + 失败路径”，不是只验主成功路径。

---

## the agent's Discretion

- 决策编号映射与文档编排结构由 the agent 统一整理到 CONTEXT.md。
- 测试工具链与 CI 粒度细节由后续计划阶段在不违背已选策略下细化。

## Deferred Ideas

None — discussion stayed within phase scope.
