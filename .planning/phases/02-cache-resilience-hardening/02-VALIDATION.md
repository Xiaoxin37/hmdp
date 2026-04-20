---
phase: 2
slug: cache-resilience-hardening
status: draft
nyquist_compliant: false
wave_0_complete: false
created: 2026-04-19
---

# Phase 2 — Validation Strategy

> Per-phase validation contract for feedback sampling during execution.

---

## Test Infrastructure

| Property | Value |
|----------|-------|
| **Framework** | JUnit 5 + Mockito + Testcontainers |
| **Config file** | 无 — 使用 @BeforeEach 手动构建 |
| **Quick run command** | `mvn -q test -Dtest=ShopCacheFacadeTest` |
| **Full suite command** | `mvn -q test` |
| **Estimated runtime** | ~30 seconds (unit) + ~60 seconds (integration) |

---

## Sampling Rate

- **After every task commit:** Run `mvn -q test -Dtest=*Test`
- **After every plan wave:** Run `mvn -q test`
- **Before `/gsd-verify-work`:** Full suite must be green
- **Max feedback latency:** 90 seconds

---

## Per-Task Verification Map

| Task ID | Plan | Wave | Requirement | Threat Ref | Secure Behavior | Test Type | Automated Command | File Exists | Status |
|---------|------|------|-------------|------------|-----------------|-----------|-------------------|-------------|--------|
| 02-01-01 | 01 | 1 | CACH-06 | T-02-09 | 参数校验（非空 keyPrefix） | unit | `mvn -q test -Dtest=CachePolicyTest` | ❌ W0 | ⬜ pending |
| 02-01-02 | 01 | 1 | CACH-06 | — | N/A | unit | `mvn -q test -Dtest=LocalCacheManagerTest` | ❌ W0 | ⬜ pending |
| 02-01-03 | 01 | 1 | CACH-04, D-02 | T-02-01 | JSON 序列化防注入 | unit | `mvn -q test -Dtest=MqConstantsTest` | ❌ W0 | ⬜ pending |
| 02-02-01 | 02 | 2 | CACH-04, D-01~04 | T-02-04 | 逻辑过期 + 异步重建防击穿 | unit | `mvn -q test -Dtest=CacheFacadeTest` | ❌ W0 | ⬜ pending |
| 02-02-01 | 02 | 2 | CACH-04, D-03 | — | Redisson 锁 + Watchdog | unit | `mvn -q test -Dtest=CacheRebuildListenerTest` | ❌ W0 | ⬜ pending |
| 02-02-02 | 02 | 2 | CACH-05, D-05~08 | T-02-08 | 延迟双删 + MQ 广播 | unit | `mvn -q test -Dtest=ShopServiceImplTest` | ❌ W0 | ⬜ pending |
| 02-03-01 | 03 | 3 | CACH-04, D-14 | T-02-04 | 嵌入式 Redis 真实读写 | integration | `mvn -q test -Dtest=CacheRebuildIntegrationTest` | ❌ W0 | ⬜ pending |
| 02-03-02 | 03 | 3 | CACH-04, D-04 | — | MQ 失败重试路径 | unit | `mvn -q test -Dtest=CacheRebuildRetryTest` | ❌ W0 | ⬜ pending |
| 02-03-03 | 03 | 3 | CACH-05, D-15 | — | 双层失效验证 | unit | `mvn -q test -Dtest=CacheInvalidateListenerTest` | ❌ W0 | ⬜ pending |
| 02-03-04 | 03 | 3 | ALL | — | 全量回归 | suite | `mvn -q test` | ✅ | ⬜ pending |

*Status: ⬜ pending · ✅ green · ❌ red · ⚠️ flaky*

---

## Wave 0 Requirements

- [ ] `src/test/java/com/sengang/cache/CacheFacadeTest.java` — CACH-04 核心测试（逻辑过期、MQ 发送）
- [ ] `src/test/java/com/sengang/service/impl/ShopServiceImplTest.java` — CACH-05 更新测试（延迟双删）
- [ ] `src/test/java/com/sengang/utils/CachePolicyTest.java` — CACH-06 策略测试
- [ ] `src/test/java/com/sengang/listener/CacheRebuildListenerTest.java` — D-02 消费者测试
- [ ] `src/test/java/com/sengang/listener/CacheInvalidateListenerTest.java` — D-08 广播测试
- [ ] `src/test/java/com/sengang/integration/CacheRebuildIntegrationTest.java` — D-14 集成测试（Testcontainers Redis）
- [ ] Testcontainers 依赖 — 用于嵌入式 Redis/MQ 测试

---

## Manual-Only Verifications

| Behavior | Requirement | Why Manual | Test Instructions |
|----------|-------------|------------|-------------------|
| 无 | — | — | — |

*All phase behaviors have automated verification.*

---

## Validation Sign-Off

- [ ] All tasks have `<automated>` verify or Wave 0 dependencies
- [ ] Sampling continuity: no 3 consecutive tasks without automated verify
- [ ] Wave 0 covers all MISSING references
- [ ] No watch-mode flags
- [ ] Feedback latency < 90s
- [ ] `nyquist_compliant: true` set in frontmatter

**Approval:** pending
