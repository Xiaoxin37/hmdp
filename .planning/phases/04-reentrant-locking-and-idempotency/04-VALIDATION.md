---
phase: 4
slug: reentrant-locking-and-idempotency
status: draft
nyquist_compliant: false
wave_0_complete: false
created: 2026-04-20
---

# Phase 4 — Validation Strategy

> Per-phase validation contract for feedback sampling during execution.

---

## Test Infrastructure

| Property | Value |
|----------|-------|
| **Framework** | JUnit 5 + Mockito |
| **Config file** | 无 — 使用 @BeforeEach 手动构建 |
| **Quick run command** | `mvn -q test -Dtest=LockTemplateTest` |
| **Full suite command** | `mvn -q test` |
| **Estimated runtime** | ~30 seconds |

---

## Sampling Rate

- **After every task commit:** Run `mvn -q test -Dtest=*Test`
- **After every plan wave:** Run `mvn -q test`
- **Before `/gsd-verify-work`:** Full suite must be green
- **Max feedback latency:** 30 seconds

---

## Per-Task Verification Map

| Task ID | Plan | Wave | Requirement | Threat Ref | Secure Behavior | Test Type | Automated Command | File Exists | Status |
|---------|------|------|-------------|------------|-----------------|-----------|-------------------|-------------|--------|
| 04-01-01 | 01 | 1 | LOCK-03 | — | LockTemplate 封装 getLock + tryLock + finally unlock | unit | `mvn -q test -Dtest=LockTemplateTest#shouldWrapLockOperations` | ❌ W0 | ⬜ pending |
| 04-01-02 | 01 | 1 | LOCK-01 | T-04-01 | Redisson 锁按 userId 维度互斥 | unit | `mvn -q test -Dtest=LockTemplateTest#shouldMutualExclude` | ❌ W0 | ⬜ pending |
| 04-02-01 | 02 | 2 | LOCK-02 | — | 可重入调用链验证 | unit | `mvn -q test -Dtest=LockTemplateTest#shouldSupportReentrant` | ❌ W0 | ⬜ pending |
| 04-02-02 | 02 | 2 | LOCK-05 | T-04-04 | 拆分后方法调用链的锁-事务配合 | integration | `mvn -q test -Dtest=SeckillConcurrencyTest` | ❌ W0 | ⬜ pending |
| 04-03-01 | 03 | 3 | LOCK-04 | T-04-03 | Watchdog 自动续期行为 | integration | `mvn -q test -Dtest=WatchdogRenewalTest` | ❌ W0 | ⬜ pending |
| 04-04-01 | 04 | 4 | SECK-04 | T-04-02 / T-04-05 | 重复消息幂等跳过（Redis + DB 双层） | integration | `mvn -q test -Dtest=SeckillIdempotencyTest` | ❌ W0 | ⬜ pending |

*Status: ⬜ pending · ✅ green · ❌ red · ⚠️ flaky*

---

## Wave 0 Requirements

- [ ] `src/test/java/com/sengang/utils/LockTemplateTest.java` — LOCK-01, LOCK-02, LOCK-03 核心测试
- [ ] `src/test/java/com/sengang/seckill/SeckillIdempotencyTest.java` — SECK-04 幂等测试
- [ ] `src/test/java/com/sengang/seckill/WatchdogRenewalTest.java` — LOCK-04 Watchdog 测试
- [ ] `src/test/java/com/sengang/seckill/SeckillConcurrencyTest.java` — LOCK-05 并发不超卖测试
- [ ] `src/main/resources/db/hmdp.sql` — 添加 DB 联合唯一索引 DDL 语句

---

## Manual-Only Verifications

| Behavior | Requirement | Why Manual | Test Instructions |
|----------|-------------|------------|-------------------|
| Watchdog 实际续期间隔 | LOCK-04 | 需要观察锁续期线程日志 | 启动应用，模拟长事务，观察 Redisson 日志中的续期消息 |
| 集群场景下锁跨节点互斥 | LOCK-05 | 需要多进程并发测试 | 启动多个服务实例，用相同 userId 并发下单，验证只有一个成功 |

---

## Threat Model

| Threat ID | Category | Severity | Description | Mitigation | Plan Ref |
|-----------|----------|----------|-------------|------------|----------|
| T-04-01 | Denial of Service | medium | 锁竞争导致拒绝服务 | Redisson 锁超时快速失败，避免阻塞 | 04-01 |
| T-04-02 | Tampering | high | 重复消息导致重复下单 | 双层幂等（Redis + DB 唯一索引） | 04-04 |
| T-04-03 | Denial of Service | medium | 锁泄漏导致死锁 | Redisson Watchdog 自动续期，进程崩溃时锁自动过期 | 04-03 |
| T-04-04 | Tampering | medium | 事务提交后锁释放导致竞态 | D-06 禁止事务内释放锁 | 04-02 |
| T-04-05 | Tampering | high | DB 唯一索引失效导致幂等绕过 | 联合唯一索引 + DuplicateKeyException 捕获 | 04-04 |

---

## Validation Sign-Off

- [ ] All tasks have `<automated>` verify or Wave 0 dependencies
- [ ] Sampling continuity: no 3 consecutive tasks without automated verify
- [ ] Wave 0 covers all MISSING references
- [ ] No watch-mode flags
- [ ] Feedback latency < 30s
- [ ] `nyquist_compliant: true` set in frontmatter

**Approval:** pending
