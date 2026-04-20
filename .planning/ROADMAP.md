# Roadmap: HMDP High-Concurrency Architecture Upgrade

## Overview

这次改造将围绕现有 `NoteFromVisit` 模块推进，先统一热点查询缓存架构，再重构秒杀请求到订单落库的异步主链路，最后把 Redisson 可重入锁、Watchdog、幂等与验证能力收口到一套可稳定运行的高并发方案中。

## Phases

- [x] **Phase 1: Cache Architecture Baseline** - 收敛商户查询缓存入口并引入分级缓存基础设施
- [x] **Phase 2: Cache Resilience Hardening** - 完善缓存穿透、击穿、雪崩治理与缓存一致性
- [x] **Phase 3: RocketMQ Seckill Pipeline** - 将秒杀链路重构为 Lua 预检 + RocketMQ 异步下单
- [x] **Phase 4: Reentrant Locking and Idempotency** - 让 Redisson 锁真正承担可重入、续期、幂等保护职责
- [ ] **Phase 5: Verification and Throughput Proof** - 补齐验证、日志与吞吐收益证明

## Phase Details

### Phase 1: Cache Architecture Baseline
**Goal**: 为高频商户查询建立清晰的分级缓存主链路和统一缓存工具层。
**Depends on**: Nothing (first phase)
**Requirements**: CACH-01, CACH-02, CACH-03
**Success Criteria** (what must be TRUE):
  1. 商户查询能够先命中本地缓存，再回落到 Redis 和数据库
  2. 热点商户缓存的真实过期时间带随机抖动，避免同批 key 同时失效
  3. 不存在的商户查询能被空值缓存挡住，减少数据库穿透
**Plans**: 3 plans

Plans:
- [x] 01-01: 盘点当前 `ShopServiceImpl` 与 `CacheUtils` 的职责边界并统一查询入口
- [x] 01-02: 引入本地缓存层与双层查询策略
- [x] 01-03: 规范缓存 key、TTL 抖动和空值缓存写入策略

### Phase 2: Cache Resilience Hardening
**Goal**: 用逻辑过期、异步重建和一致性失效策略补齐缓存治理闭环。
**Depends on**: Phase 1
**Requirements**: CACH-04, CACH-05, CACH-06
**Success Criteria** (what must be TRUE):
  1. 热点商户缓存过期时不会把所有请求直接打到数据库
  2. 商户更新后本地缓存与 Redis 缓存都能按统一策略失效
  3. 缓存工具层可复用于更多热点查询，不再只服务单一业务方法
**Plans**: 3 plans

Plans:
- [x] 02-01-PLAN.md — 建立通用缓存策略抽象层和 MQ 消息基础设施 (Wave 1)
- [x] 02-02-PLAN.md — 实现逻辑过期读取链路与延迟双删更新链路 (Wave 2)
- [x] 02-03-PLAN.md — 为缓存治理补充验证用例和回归检查 (Wave 3)

### Phase 3: RocketMQ Seckill Pipeline
**Goal**: 把秒杀主链路统一为 Lua 原子预检 + RocketMQ 异步下单 + 消费端落库。
**Depends on**: Phase 2
**Requirements**: SECK-01, SECK-02, SECK-03, RELI-03
**Success Criteria** (what must be TRUE):
  1. 秒杀请求线程只做 Lua 资格裁决、订单号生成和 RocketMQ 消息投递
  2. Lua 脚本能原子判断库存与重复下单资格
  3. 仓库中不再保留 RabbitMQ/Redis Stream 与 RocketMQ 的混合主链路歧义
**Plans**: 4 plans

Plans:
- [x] 03-01-PLAN.md — 清点当前秒杀消息链路并定义 RocketMQ 常量与消息体 (Wave 1)
- [x] 03-02-PLAN.md — 补全 Lua 脚本中的库存与一人一单原子处理 (Wave 2)
- [x] 03-03-PLAN.md — 接入 RocketMQ 生产者并重写秒杀投递流程 (Wave 3)
- [x] 03-04-PLAN.md — 实现 RocketMQ 消费者并清理 RabbitMQ 混合链路 (Wave 4)

### Phase 4: Reentrant Locking and Idempotency
**Goal**: 让 Redisson 在秒杀核心写路径中真实承担可重入锁、Watchdog 续期和幂等保护职责。
**Depends on**: Phase 3
**Requirements**: SECK-04, LOCK-01, LOCK-02, LOCK-03, LOCK-04, LOCK-05
**Success Criteria** (what must be TRUE):
  1. 同一用户的并发订单消息在集群场景下只能串行进入核心写路径
  2. 业务代码中存在同线程重复进入同一把 `userId` 锁的场景，并依赖可重入特性而不是侥幸工作
  3. 慢消费或长事务时锁不会因为固定租期过短而提前失效
  4. 重复消息、消息重试和重复请求都不会导致重复订单或超卖
**Plans**: 4 plans

Plans:
- [ ] 04-01-PLAN.md — 创建 LockTemplate 统一入口和 Watchdog 自动续期 (Wave 1)
- [ ] 04-02-PLAN.md — 拆分订单方法验证可重入调用链 (Wave 2)
- [ ] 04-03-PLAN.md — 验证 Watchdog 自动续期行为 (Wave 3)
- [ ] 04-04-PLAN.md — 添加 DB 联合唯一索引和幂等保护层 (Wave 4)

### Phase 5: Verification and Throughput Proof
**Goal**: 用测试、日志和基线验证说明缓存与秒杀改造确实达成预期目标。
**Depends on**: Phase 4
**Requirements**: SECK-05, RELI-01, RELI-02
**Success Criteria** (what must be TRUE):
  1. 缓存击穿、穿透和雪崩治理具备可复现验证手段
  2. 秒杀链路具备日志、状态标记或测试，能验证幂等与锁行为
  3. 项目中有明确证据说明异步削峰带来了吞吐收益或承载能力提升
**Plans**: 3 plans

Plans:
- [ ] 05-01: 为缓存与秒杀核心路径补测试和日志
- [ ] 05-02: 补充吞吐验证方案与基线说明
- [ ] 05-03: 汇总最终机制说明与回归验证结论

## Progress

**Execution Order:**
Phases execute in numeric order: 1 → 2 → 3 → 4 → 5

| Phase | Plans Complete | Status | Completed |
|-------|----------------|--------|-----------|
| 1. Cache Architecture Baseline | 3/3 | Complete | 2026-04-19 |
| 2. Cache Resilience Hardening | 3/3 | Complete | 2026-04-19 |
| 3. RocketMQ Seckill Pipeline | 4/4 | Complete | 2026-04-20 |
| 4. Reentrant Locking and Idempotency | 0/4 | Ready for execution | - |
| 5. Verification and Throughput Proof | 0/3 | Not started | - |
