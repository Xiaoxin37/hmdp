---
status: complete
phase: 03-rocketmq-seckill-pipeline
source:
  - .planning/phases/03-rocketmq-seckill-pipeline/03-01-SUMMARY.md
  - .planning/phases/03-rocketmq-seckill-pipeline/03-02-SUMMARY.md
  - .planning/phases/03-rocketmq-seckill-pipeline/03-03-SUMMARY.md
  - .planning/phases/03-rocketmq-seckill-pipeline/03-04-SUMMARY.md
started: 2026-04-20T15:22:00+08:00
updated: 2026-04-20T16:03:00+08:00
---

## Current Test

[testing complete]

## Tests

### 1. Cold Start Smoke Test
expected: Kill running app, start from scratch with Docker MySQL/Redis/RocketMQ, service boots and key API can be called.
result: pass
notes: Docker services all healthy; Spring Boot started on `8081`; RocketMQ producer/consumer containers registered.

### 2. Seckill Test Data Preparation
expected: Create seckill voucher via `/voucher/seckill`; verify MySQL row and Redis stock key initialized.
result: pass
notes: Created voucher `id=11`; `tb_seckill_voucher(voucher_id=11, stock=2)`; `seckill:stock:11=2`.

### 3. Seckill Transaction Listener Payload Parsing
expected: `executeLocalTransaction()` can correctly parse transaction message and execute Lua pre-check.
result: pass
notes: Logs show `Lua 预检成功` for first request; no `payload=class [B` type mismatch errors.

### 4. One-Order-Per-User + Stock Decrease + Persistence
expected: First order per user succeeds, duplicate request is rejected, stock decrements, orders persisted.
result: pass
notes: User10 first success then duplicate fail; User11 first success then duplicate fail; DB has 2 orders (users 10/11); `tb_seckill_voucher.stock=0`; Redis set `seckill:order:11` contains `10,11`.

### 5. API Return Consistency on Transaction Rollback
expected: When Lua pre-check rollback (duplicate/no stock), API should return failure instead of fake success.
result: pass
notes: Duplicate requests returned `{\"success\":false,\"errorMsg\":\"库存不足或不能重复下单\"}`.

### 6. DLQ/Retry Chain Verification
expected: Consumer failure triggers retry then DLQ compensation (`srem` + pending key cleanup).
result: issue
reported: "已实测触发 3 次消费失败并入 DLQ，但退避节奏与文档期望 1s/5s/10s 不一致，实际接近 RocketMQ 默认延迟级别。"
severity: major
notes: |
  Failure injection method:
  - Created voucher `id=12`, stock=1.
  - Stopped MySQL container to force consumer DB transaction failure.
  - Triggered one seckill request, got `orderId=311958541453754377`.

  Retry evidence (same orderId):
  - 15:58:28.994 first consume start
  - 15:59:09.081 second consume start
  - 16:00:09.135 third consume start
  - 16:01:39.240 fourth consume start
  - failure logs show `reconsumeTimes: 0`, `1`, `2` (max retry threshold reached afterward)
  - broker DLQ topic `%DLQ%seckill-order-consumer` max offset = 1 (message routed to DLQ)

  Observed timing:
  - Each attempt spent ~30s on DB connection timeout (Hikari timeout).
  - Net spacing indicates retry delay closer to ~10s, ~30s, ~60s (after subtracting 30s execution timeout), not 1s/5s/10s.

## Summary

total: 6
passed: 5
issues: 1
pending: 0
skipped: 0

## Fixed Gaps

- truth: "秒杀请求必须在事务回调中正确解析消息体并执行 Lua 资格校验，成功后才提交事务消息。"
  status: fixed
  fix:
    - "VoucherOrderServiceImpl 使用 `sendMessageInTransaction(..., orderMsg)` 传递事务参数"
    - "SeckillOrderTransactionListener 新增统一消息解析逻辑，兼容 `arg` / `SeckillOrderMessage` / `byte[]` / `String`"
  evidence:
    - "事务监听日志出现 `Lua 预检成功`，并成功消费落库"
    - "不再出现 payload 类型不匹配报错"

- truth: "事务回滚场景不能向调用方返回假成功。"
  status: fixed
  fix:
    - "VoucherOrderServiceImpl 根据 `TransactionSendResult.localTransactionState` 返回失败结果（ROLLBACK/UNKNOW）"
  evidence:
    - "重复下单接口返回失败（库存不足或不能重复下单）"
