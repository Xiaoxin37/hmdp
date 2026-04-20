---
phase: 03-rocketmq-seckill-pipeline
plan: 01
subsystem: seckill-mq
tags: [rocketmq, constants, message-body, infrastructure]
requires: []
provides:
  - SECKILL_ORDER_TOPIC constant
  - SECKILL_PENDING_KEY_PREFIX constant  
  - SeckillOrderMessage class
affects:
  - VoucherOrderServiceImpl (future)
  - SeckillOrderConsumer (future)
  - SeckillOrderTransactionListener (future)
tech_stack:
  added:
    - RocketMQ topic constants
    - Redis pending order marker constants
  patterns:
    - Message body pattern (matches CacheRebuildMessage)
key_files:
  created:
    - NoteFromVisit/src/main/java/com/sengang/seckill/message/SeckillOrderMessage.java
  modified:
    - NoteFromVisit/src/main/java/com/sengang/utils/MqConstants.java
    - NoteFromVisit/src/main/java/com/sengang/utils/RedisConstants.java
decisions:
  - D-03: Retry 3 times + dead-letter queue pattern
  - D-04: Half-message mechanism for seckill orders
  - D-06: Order ID generated before Lua pre-check via RedisIdWorker
duration_seconds: 120
completed_date: "2026-04-20"
---

# Phase 3 Plan 01: RocketMQ Constants and Message Body Summary

## One-Liner

Defined RocketMQ seckill Topic/Consumer Group/Tag constants, Redis pending order marker constants, and created SeckillOrderMessage to establish messaging infrastructure for the seckill pipeline.

## Tasks Completed

| Task | Name | Commit | Files |
|------|------|--------|-------|
| 1 | Extend MqConstants with seckill RocketMQ constants | 1e77aac | MqConstants.java |
| 2 | Extend RedisConstants with pending order marker constants | fb6fb7f | RedisConstants.java |
| 3 | Create SeckillOrderMessage message body | 5df9912 | SeckillOrderMessage.java |

## What Was Built

### MqConstants Extensions

Added seckill RocketMQ constants following Phase 2 CACHE_* naming pattern:

```java
// === 秒杀订单 RocketMQ Topic (D-03, D-04) ===
String SECKILL_ORDER_TOPIC = "seckill-order";
String SECKILL_ORDER_CONSUMER_GROUP = "seckill-order-consumer";
String SECKILL_ORDER_TAG = "create";
String SECKILL_TRANSACTION_PRODUCER_GROUP = "seckill-transaction-producer";

// === 死信 Topic (D-03, D-08) ===
String SECKILL_DLQ_CONSUMER_GROUP = "seckill-dlq-consumer";
```

### RedisConstants Extensions

Added pending order marker constants for D-05 (transaction callback):

```java
public static final String SECKILL_PENDING_KEY_PREFIX = "seckill:order:";
public static final Long SECKILL_PENDING_TTL_MINUTES = 5L;
public static final String SECKILL_ORDER_KEY_PREFIX = "seckill:order:";
```

Key structure: `seckill:order:{voucherId}:{userId}:pending`

### SeckillOrderMessage

Message body class implementing `Serializable` with:
- `orderId`: Global unique ID from RedisIdWorker
- `userId`: User ID from UserHolder
- `voucherId`: Seckill voucher ID
- `from(VoucherOrder)`: Factory method for producer
- `toVoucherOrder()`: Conversion method for consumer

## Deviations from Plan

None - plan executed exactly as written.

## Verification

- [x] `mvn -q compile` passed (with Java 21)
- [x] MqConstants.java contains SECKILL_ORDER_TOPIC constant
- [x] RedisConstants.java contains SECKILL_PENDING_KEY_PREFIX constant
- [x] SeckillOrderMessage.java exists with orderId, userId, voucherId fields

## Self-Check: PASSED

- [x] MqConstants.java exists
- [x] RedisConstants.java exists
- [x] SeckillOrderMessage.java exists
- [x] Commit 1e77aac in git log
- [x] Commit fb6fb7f in git log
- [x] Commit 5df9912 in git log

## Next Steps

- 03-02: Create SeckillOrderTransactionListener for half-message mechanism
- 03-03: Create SeckillOrderConsumer and SeckillDeadLetterConsumer
- 03-04: Modify seckill.lua to enable sadd for one-order-per-user
- 03-05: Remove RabbitMQ and Redis Stream legacy code
