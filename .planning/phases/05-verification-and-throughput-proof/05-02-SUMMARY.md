---
phase: "05"
plan: "05-02"
subsystem: "benchmark"
tags: ["throughput", "benchmark", "seckill", "async"]
requirements_provided: []
requirements_required: []
requirements_affected: ["seckill-async-pipeline"]
tech_stack:
  added: ["JUnit 5", "Mockito", "System.nanoTime()"]
  patterns: ["mock-based benchmark", "CountDownLatch concurrency", "spy-based latency injection"]
key_files:
  created:
    - "NoteFromVisit/src/test/java/com/sengang/seckill/SeckillBenchmarkTest.java"
    - ".planning/phases/05-verification-and-throughput-proof/05-THROUGHPUT-RESULTS.md"
  modified: []
decisions:
  - "Used Mockito spy on save() for sync DB latency simulation (real ServiceImpl.save() hits DB)"
  - "Skipped real RocketMQ test due to Docker Desktop API compatibility issue"
  - "Benchmark uses System.nanoTime() as project does not include JMH"
metrics:
  duration_seconds: 180
  completed_date: "2026-04-21T11:09:00Z"
---

# Phase 05 Plan 05-02: Throughput Benchmark Script Summary

## One-liner

Mock-based benchmark comparing sync DB-write vs async MQ-queue seckill modes, showing 2.9-4.1x throughput improvement and 71% P99 latency reduction with async.

## Tasks Completed

| # | Task | Commit | Files |
|---|------|--------|-------|
| 1 | SeckillBenchmarkTest | `32b5c76^` (`af46244`) | `SeckillBenchmarkTest.java` |
| 2 | Throughput Results Document | `32b5c76` | `05-THROUGHPUT-RESULTS.md` |

## Deviations from Plan

### Auto-fixed Issues

**1. [Rule 1 - Bug] Fixed UserInfo class reference**
- **Found during:** Task 1 compilation
- **Issue:** Plan referenced `UserInfo` but project uses `UserDTO` in `com.sengang.dto`
- **Fix:** Changed import and instantiation from `UserInfo` to `UserDTO`
- **Files modified:** `SeckillBenchmarkTest.java`

**2. [Rule 3 - Blocking] Fixed TransactionSendResult constructor**
- **Found during:** Task 1 compilation
- **Issue:** `new TransactionSendResult(sendResult)` doesn't exist in this RocketMQ version (no-arg constructor only)
- **Fix:** Mocked `TransactionSendResult` directly with Mockito instead of instantiating
- **Files modified:** `SeckillBenchmarkTest.java`

**3. [Rule 3 - Blocking] Fixed SeckillVoucherService mock chain**
- **Found during:** Task 1 compilation
- **Issue:** `update()` on `SeckillVoucherService` returns `UpdateChainWrapper<SeckillVoucher>`, not raw `UpdateWrapper`
- **Fix:** Changed mock type from `UpdateWrapper` to `UpdateChainWrapper`
- **Files modified:** `SeckillBenchmarkTest.java`

**4. [Rule 1 - Bug] Fixed sync benchmark success rate (0%)**
- **Found during:** Task 1 execution
- **Issue:** Sync benchmark called `deductStockAndSave()` which invokes `ServiceImpl.save()` hitting real DB instead of mock
- **Fix:** Used `Mockito.spy()` to stub `save()` method with simulated latency instead of mocking `self` field
- **Files modified:** `SeckillBenchmarkTest.java`

**5. [Rule 1 - Bug] Fixed real RocketMQ test crash on Docker unavailability**
- **Found during:** Task 1 execution
- **Issue:** `assumeTrue()` evaluated after `GenericContainer` construction attempt, causing exception before assumption
- **Fix:** Wrapped container creation in try-catch, call `assumeTrue(false)` on failure
- **Files modified:** `SeckillBenchmarkTest.java`

## Benchmark Results

| Metric | Sync | Async | Improvement |
|--------|------|-------|-------------|
| 100 QPS | 1,444 | 4,382 | 3.0x |
| 500 QPS | 6,131 | 25,243 | 4.1x |
| 1000 QPS | 10,078 | 29,071 | 2.9x |
| P99 Latency | 80 ms | 23 ms | -71% |
| Avg Latency | 54 ms | 6 ms | -89% |
| Queue depth QPS | - | 179,582 | - |

## Self-Check: PASSED

- [x] `SeckillBenchmarkTest.java` exists at `NoteFromVisit/src/test/java/com/sengang/seckill/SeckillBenchmarkTest.java`
- [x] `05-THROUGHPUT-RESULTS.md` exists at `.planning/phases/05-verification-and-throughput-proof/05-THROUGHPUT-RESULTS.md`
- [x] Both commits exist: `af46244` (test) and `32b5c76` (docs)
- [x] `mvn test -Dtest=SeckillBenchmarkTest` passes (3 tests, 1 skipped, 0 failures)
