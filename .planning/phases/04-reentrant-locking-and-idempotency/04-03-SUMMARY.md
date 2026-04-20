---
plan: 04-03
status: complete
---

## Plan 04-03: Watchdog Renewal Integration Test

**Status:** Complete

### What was built

Created `WatchdogRenewalTest.java` at `NoteFromVisit/src/test/java/com/sengang/seckill/` with 5 integration tests, all passing:

1. **longRunningTaskShouldNotExpireLock** — 35s task completes successfully (Watchdog auto-renewal prevents premature lock expiration)
2. **lockShouldBeMutuallyExclusiveDuringExecution** — Concurrent thread cannot acquire lock while another thread holds it
3. **lockShouldBeReleasedInFinallyBlock** — Lock released after task completion
4. **lockShouldBeReleasedEvenOnTaskException** — Lock released even when task throws RuntimeException
5. **watchdogRenewsLockPeriodically** — Watchdog maintains ~30s lease with auto-renewal

### Key findings

- Redisson Watchdog sets a 30s lease (remainTimeToLive returns ~29999ms), not -1
- Lease auto-renews while the holding thread remains alive
- 35s long task completes without expiration — Watchdog working correctly

### Verification
- All 5 tests pass
- Uses Docker Redis on 127.0.0.1:6379 with password authentication
