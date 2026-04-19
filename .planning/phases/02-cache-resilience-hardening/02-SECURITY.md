---
phase: 02
slug: cache-resilience-hardening
status: verified
threats_open: 0
asvs_level: 1
created: "2026-04-19"
---

# Phase 2 — Security

> Per-phase security contract: threat register, accepted risks, and audit trail.

---

## Trust Boundaries

| Boundary | Description | Data Crossing |
|----------|-------------|---------------|
| MQ Producer -> MQ Broker | 消息体使用 JSON 序列化 | CacheRebuildMessage, CacheInvalidateMessage |
| MQ Broker -> MQ Consumer | 消费者验证消息体完整性 | JSON 反序列化 |
| Client -> API | shopId 参数验证非空 | Long shopId |
| Redis -> Application | Redis 返回值可能为空或格式异常 | String json |
| Test Code -> Production Code | 测试代码隔离 | 无生产数据 |

---

## Threat Register

| Threat ID | Category | Component | Disposition | Mitigation | Status |
|-----------|----------|-----------|-------------|------------|--------|
| T-02-01 | Tampering | CacheRebuildMessage | mitigate | Jackson JSON 序列化 (@Data + Serializable) | closed |
| T-02-02 | Tampering | CacheInvalidateMessage | mitigate | Jackson JSON 序列化 (@Data + Serializable) | closed |
| T-02-03 | Denial of Service | LocalCacheManager | accept | Caffeine 已配置 maximumSize 限制 | closed |
| T-02-04 | Denial of Service | CacheFacade.getWithLogicalExpire | mitigate | 逻辑过期返回旧值 + MQ 异步重建，避免击穿 | closed |
| T-02-05 | Tampering | CacheRebuildMessage | mitigate | Jackson JSON 序列化 | closed |
| T-02-06 | Denial of Service | CacheRebuildListener | mitigate | Redisson 锁 + Watchdog 保证重建互斥 | closed |
| T-02-07 | Information Disclosure | CacheInvalidateMessage | accept | 消息体不含敏感数据，仅含 key 前缀和 ID | closed |
| T-02-08 | Denial of Service | ShopServiceImpl.updateShop | mitigate | 延迟双删解决并发读写不一致 | closed |
| T-02-09 | Tampering | shopId parameter | mitigate | updateShop 入口验证 id 非空 | closed |
| T-02-10 | Information Disclosure | Test Logs | accept | 测试日志不含生产敏感数据 | closed |
| T-02-11 | Denial of Service | Test Execution | accept | 测试执行不影响生产环境 | closed |

---

## Accepted Risks Log

| Risk ID | Threat Ref | Rationale | Accepted By | Date |
|---------|------------|-----------|-------------|------|
| AR-02-01 | T-02-03 | LocalCacheManager 使用 Caffeine 已配置 maximumSize，DoS 风险可控 | Claude | 2026-04-19 |
| AR-02-02 | T-02-07 | CacheInvalidateMessage 仅含业务标识（keyPrefix/id），不含用户敏感数据 | Claude | 2026-04-19 |
| AR-02-03 | T-02-10 | 测试日志仅含调试信息，不暴露生产配置或用户数据 | Claude | 2026-04-19 |
| AR-02-04 | T-02-11 | 测试执行在隔离环境，不访问生产资源 | Claude | 2026-04-19 |

---

## Security Audit Trail

| Audit Date | Threats Total | Closed | Open | Run By |
|------------|---------------|--------|------|--------|
| 2026-04-19 | 11 | 11 | 0 | Claude (gsd-secure-phase) |

---

## Sign-Off

- [x] All threats have a disposition (mitigate / accept / transfer)
- [x] Accepted risks documented in Accepted Risks Log
- [x] `threats_open: 0` confirmed
- [x] `status: verified` set in frontmatter

**Approval:** verified 2026-04-19
