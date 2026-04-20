# HMDP High-Concurrency Architecture Upgrade

## What This Is

这是一个基于 Spring Boot、Redis、MySQL 的黑马点评 brownfield 项目，当前已经具备登录、店铺查询、秒杀、关注推送、点评等核心能力。当前这轮工作的目标不是从零做业务，而是在已有功能上完善高并发缓存、秒杀异步链路和分布式可重入锁机制，让系统在集群与高流量场景下更稳、更清晰、更可验证。

## Core Value

在高并发场景下，店铺查询和秒杀下单必须稳定、可兜底、可验证，且不能因为集群部署引入超卖、重复下单或缓存失效风暴。

## Requirements

### Validated

- ✓ 用户登录、店铺查询、优惠券秒杀、关注推送、点评等基础业务已存在于当前仓库
- ✓ 项目已接入 Redis、RabbitMQ、MyBatis-Plus、JWT 等基础设施

### Active

- [ ] 构建分级缓存架构，为高频商户查询提供本地缓存 + Redis 双层缓存能力
- [ ] 用随机 TTL、逻辑过期、空值缓存完善缓存雪崩、击穿、穿透治理链路
- [ ] 重构秒杀下单流程，形成 Lua 预检 + MQ 异步削峰 + 数据库事务落库的清晰主链路
- [ ] 将当前秒杀消息链路迁移到 RocketMQ 并沉淀可靠的订单投递与消费模型
- [ ] 落地基于 Redisson 的分布式可重入锁方案，并在业务链路中真实使用可重入特性
- [ ] 利用 Watchdog 机制避免长事务或慢消费时锁提前释放
- [ ] 提升秒杀链路幂等性与可观测性，支持重试、补偿和问题定位

### Out of Scope

- 前端页面改版或新业务功能扩展 — 本轮只聚焦高并发机制完善，不扩业务面
- 登录、关注、点评等非热点链路重写 — 当前优先级低于缓存和秒杀核心链路
- 全量基础设施替换或微服务拆分 — 目标是完善现有单体架构下的高并发能力，而不是整体重构系统形态

## Context

- 仓库是 brownfield 项目，当前主要包含 `NoteFromVisit` 与 `hm-dianping` 两个模块，其中高并发机制实现主要集中在 `NoteFromVisit`
- 当前商户查询已经具备空值缓存、随机 TTL、逻辑过期等雏形，但尚未形成明确的分级缓存架构，也缺少本地缓存层
- 当前秒杀链路已使用 Lua 脚本、RabbitMQ、Redisson，但逻辑存在演进中的混用痕迹，例如 Redis Stream 旧代码保留、Lua 中一人一单标记不完整、Redisson 仅被当作普通分布式锁使用
- 用户希望最终达成三件事：更完善的缓存治理、更高吞吐的秒杀异步架构、以及真正体现可重入语义的分布式锁方案

## Constraints

- **Tech stack**: 以现有 Spring Boot + Redis + MySQL 代码栈为基础推进 — 避免为了优化目标引入过重迁移成本
- **Messaging**: 秒杀异步下单目标中明确要求 RocketMQ — 后续设计与实现需要围绕 RocketMQ 取代当前 RabbitMQ 链路
- **Brownfield**: 必须兼容现有业务表结构、Service 层和缓存 key 体系 — 减少改造风险并保持渐进演进
- **Concurrency**: 方案必须覆盖集群部署与高并发场景 — 不能只在单机或单线程条件下成立
- **Idempotency**: 秒杀订单链路必须具备幂等保护 — 应对消息重试、重复消费、长事务和异常恢复

## Key Decisions

| Decision | Rationale | Outcome |
|----------|-----------|---------|
| 以 `NoteFromVisit` 作为本轮高并发改造主模块 | 当前缓存、秒杀、Redisson 代码都集中在这里，改造路径最短 | — Pending |
| 先初始化 `.planning` 再进入 phase 级执行 | 用户目标明确，但仓库尚未建立规划上下文 | ✓ Good |
| 跳过 brownfield codebase map，直接初始化项目 | 用户已明确选择先落规划骨架，再逐 phase 补足映射 | ⚠️ Revisit |
| 秒杀主链路目标切换为 RocketMQ 异步下单 | 这是用户明确要求，且有助于清理当前 RabbitMQ/Stream 混用状态 | — Pending |
| 锁设计要体现“核心写路径可重复进入同一把锁” | 仅使用 Redisson API 不等于真正用到了可重入特性 | — Pending |

---
*Last updated: 2026-04-19 after gsd-new-project initialization*
