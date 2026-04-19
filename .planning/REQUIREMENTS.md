# Requirements: HMDP High-Concurrency Architecture Upgrade

**Defined:** 2026-04-19
**Core Value:** 在高并发场景下，店铺查询和秒杀下单必须稳定、可兜底、可验证，且不能因为集群部署引入超卖、重复下单或缓存失效风暴。

## v1 Requirements

### Caching

- [ ] **CACH-01**: 高频商户查询支持本地缓存与 Redis 组成的分级缓存架构
- [ ] **CACH-02**: 热点商户缓存写入时带随机 TTL，避免同批缓存集中失效导致雪崩
- [ ] **CACH-03**: 查询链路对不存在商户使用空值缓存，避免缓存穿透反复打到数据库
- [x] **CACH-04**: 热点商户缓存支持 Redis 逻辑过期与异步重建，避免缓存击穿直接压垮数据库 (partially complete - infrastructure ready)
- [ ] **CACH-05**: 商户更新流程在数据库与缓存之间具备明确的一致性策略，并能使本地缓存与 Redis 一并失效
- [x] **CACH-06**: 缓存工具层可复用于不同查询场景，而不是只绑定单一 `ShopService` 实现 (partially complete - CachePolicy + LocalCacheManager abstractions done)

### Seckill

- [ ] **SECK-01**: 秒杀资格校验通过 Lua 脚本原子完成库存预检与一人一单预判
- [ ] **SECK-02**: 秒杀请求通过 RocketMQ 异步投递订单消息，实现流量削峰
- [ ] **SECK-03**: 秒杀请求线程只负责资格裁决与消息投递，不直接执行数据库落单
- [ ] **SECK-04**: 订单消费者具备幂等处理能力，能够应对重复消息、重试和异常恢复
- [ ] **SECK-05**: 秒杀链路需要保留可验证的吞吐优化点，能够说明比同步下单具备更高承载能力

### Locking

- [ ] **LOCK-01**: 秒杀订单核心写路径使用 Redisson 分布式锁按 `userId` 维度互斥
- [ ] **LOCK-02**: 业务逻辑中要真实出现同线程重复进入同一把锁的场景，并依赖可重入特性保证安全
- [ ] **LOCK-03**: 锁获取封装为统一入口，避免未来新增入口绕过并发保护
- [ ] **LOCK-04**: 长事务或慢消费场景依赖 Redisson Watchdog 自动续期，避免锁提前释放
- [ ] **LOCK-05**: 锁与数据库事务共同保证集群场景下不超卖、不重复下单

### Reliability

- [ ] **RELI-01**: 秒杀与缓存核心链路具备必要日志或状态标记，便于定位并发问题
- [ ] **RELI-02**: 关键改造点具备测试或可执行验证手段，至少覆盖缓存击穿/穿透治理和秒杀幂等保护
- [ ] **RELI-03**: 规划中明确从当前 RabbitMQ 实现迁移到 RocketMQ 的兼容与替换策略

## v2 Requirements

### Observability

- **OBS-01**: 建立更系统的并发指标面板，覆盖缓存命中率、MQ 堆积、订单重试次数
- **OBS-02**: 为热点 key 重建和秒杀锁竞争加入可视化告警

### Capacity

- **CAP-01**: 为秒杀链路补充压测脚本与基线报告
- **CAP-02**: 为分级缓存增加预热策略与批量刷新能力

## Out of Scope

| Feature | Reason |
|---------|--------|
| 商户前台 UI 改造 | 本轮目标是机制完善，不做体验层改版 |
| 关注、点赞、点评链路并发重构 | 不是当前三项目标的一部分 |
| 微服务拆分或中间件平台化 | 超出本轮 brownfield 渐进式改造范围 |

## Traceability

| Requirement | Phase | Status |
|-------------|-------|--------|
| CACH-01 | Phase 1 | Pending |
| CACH-02 | Phase 1 | Pending |
| CACH-03 | Phase 1 | Pending |
| CACH-04 | Phase 2 | In Progress |
| CACH-05 | Phase 2 | Pending |
| CACH-06 | Phase 2 | In Progress |
| SECK-01 | Phase 3 | Pending |
| SECK-02 | Phase 3 | Pending |
| SECK-03 | Phase 3 | Pending |
| SECK-04 | Phase 4 | Pending |
| SECK-05 | Phase 5 | Pending |
| LOCK-01 | Phase 4 | Pending |
| LOCK-02 | Phase 4 | Pending |
| LOCK-03 | Phase 4 | Pending |
| LOCK-04 | Phase 4 | Pending |
| LOCK-05 | Phase 4 | Pending |
| RELI-01 | Phase 5 | Pending |
| RELI-02 | Phase 5 | Pending |
| RELI-03 | Phase 3 | Pending |

**Coverage:**
- v1 requirements: 19 total
- Mapped to phases: 19
- Unmapped: 0 ✓

---
*Requirements defined: 2026-04-19*
*Last updated: 2026-04-19 after initial definition*
