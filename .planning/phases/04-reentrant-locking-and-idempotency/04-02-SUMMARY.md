---
plan: 04-02
status: complete
---

## Plan 04-02: Refactor VoucherOrderServiceImpl with LockTemplate

**Status:** Complete

### What was built

Replaced direct Redisson `RLock` usage in `handleVoucherOrder` with `LockTemplate.executeWithLock`. Split `createVoucherOrder` into:
- `checkOneOrder` — user duplicate purchase check + delegates to deductStockAndSave (`@Transactional`)
- `deductStockAndSave` — stock deduction via optimistic CAS + order save

`createVoucherOrder` kept as `@Deprecated` delegating to `checkOneOrder` for backwards compatibility.

### Reentrant chain

`handleVoucherOrder` → `lockTemplate.executeWithLock(lock:order:{userId})` → `self.checkOneOrder`

The lock key uses `userId`, so the same thread re-enters the same lock when checkOneOrder is called within the locked block. Redisson `RLock` is reentrant by design.

### Files modified
- `VoucherOrderServiceImpl.java` — refactored lock usage, split methods
- `VoucherOrderService.java` — added `checkOneOrder` interface method

### Verification
- Compilation succeeds
- No direct `RLock`/`tryLock`/`unlock` code remains in handleVoucherOrder
- `LockTemplate` injected and used for all lock operations
