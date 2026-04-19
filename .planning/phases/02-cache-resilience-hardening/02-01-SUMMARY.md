---
phase: 02-cache-resilience-hardening
plan: 01
subsystem: cache
tags: [cache-policy, local-cache, mq, rocketmq, cache-rebuild, cache-invalidate]
dependency_graph:
  requires: [phase-01-baseline]
  provides: [CachePolicy, LocalCacheManager, CacheRecord, MqConstants, CacheRebuildMessage, CacheInvalidateMessage]
  affects: [ShopLocalCache, RedisConstants]
tech_stack:
  added: [Lombok @Builder/@Default, Caffeine LocalCacheManager, RocketMQ message bodies]
  patterns: [Strategy pattern via CachePolicy, Interface abstraction via LocalCacheManager, JSON-serializable message bodies]
key_files:
  created:
    - NoteFromVisit/src/main/java/com/sengang/utils/CachePolicy.java
    - NoteFromVisit/src/main/java/com/sengang/cache/CacheRecord.java
    - NoteFromVisit/src/main/java/com/sengang/cache/LocalCacheManager.java
    - NoteFromVisit/src/main/java/com/sengang/cache/message/CacheRebuildMessage.java
    - NoteFromVisit/src/main/java/com/sengang/cache/message/CacheInvalidateMessage.java
    - NoteFromVisit/src/test/java/com/sengang/utils/CachePolicyTest.java
    - NoteFromVisit/src/test/java/com/sengang/cache/CacheRecordTest.java
  modified:
    - NoteFromVisit/src/main/java/com/sengang/cache/ShopLocalCache.java
    - NoteFromVisit/src/main/java/com/sengang/utils/MqConstants.java
    - NoteFromVisit/src/main/java/com/sengang/utils/RedisConstants.java
decisions:
  - CachePolicy 使用 Lombok @Builder 模式，支持泛型 <T, ID>，内含 @Builder.Default 字段提供合理默认值
  - LocalCacheManager 接口定义 getIfPresent/put/evict/invalidateAll/getCacheName 五个方法
  - ShopLocalCache 实现 LocalCacheManager<Long, Shop>，保留 @Deprecated put(Shop) 方法兼容现有代码
  - MQ 常量使用 RocketMQ 语义（Topic/ConsumerGroup/Tag），为后续迁移做准备
  - RedisConstants 新增 LOCK_CACHE_REBUILD_KEY 和 DELAY_DELETE 常量，Redisson 锁租期设为 -1 启用 Watchdog
metrics:
  duration: 320s
  completed: "2026-04-19"
  tasks_completed: 3
  files_created: 7
  files_modified: 3
---

# Phase 2 Plan 01: Cache Policy and MQ Infrastructure Summary

Lombok Builder 模式 CachePolicy 泛型策略类 + LocalCacheManager 接口抽象 + RocketMQ 缓存重建/失效消息体

## Tasks Completed

| Task | Name | Commit | Key Files |
|------|------|--------|-----------|
| 1 | 创建 CachePolicy 通用缓存策略类 | 602f707 | CachePolicy.java, CacheRecord.java, CachePolicyTest.java, CacheRecordTest.java |
| 2 | 抽象 LocalCacheManager 接口并重构 ShopLocalCache | 59c64d0 | LocalCacheManager.java, ShopLocalCache.java |
| 3 | 扩展 MQ 常量与创建缓存消息体 | 09bb426 | MqConstants.java, CacheRebuildMessage.java, CacheInvalidateMessage.java, RedisConstants.java |

## Verification Results

- `mvn -q compile`: PASSED
- `mvn -q test -Dtest=CachePolicyTest,CacheRecordTest`: PASSED
- `mvn -q test -Dtest=ShopCacheFacadeTest`: PASSED
- CachePolicy.java contains keyPrefix, type, logicalExpireSeconds, dbFallback fields: CONFIRMED
- LocalCacheManager.java defines getIfPresent, put, evict, invalidateAll, getCacheName: CONFIRMED
- MqConstants.java contains CACHE_REBUILD_TOPIC, CACHE_INVALIDATE_TOPIC: CONFIRMED

## Decisions Made

1. **CachePolicy 使用 @Builder/@Default**: Lombok Builder 提供流畅的链式构建体验，@Builder.Default 确保未设置的字段有合理默认值（nullCacheTtlMinutes=2, redisTtlMinutes=30, redisTtlJitterMinutes=10）
2. **LocalCacheManager 泛型接口**: 使用 <K, V> 泛型参数支持不同 key/value 类型的本地缓存场景，不再局限于 Shop
3. **ShopLocalCache 向后兼容**: 保留 @Deprecated put(Shop) 方法，现有调用代码无需立即修改
4. **RocketMQ 语义常量**: MqConstants 使用 Topic/ConsumerGroup/Tag 三级命名，符合 RocketMQ 消息模型
5. **Redisson Watchdog 锁租期**: LOCK_CACHE_REBUILD_LEASE_TIME 设为 -1，启用 Watchdog 自动续期机制

## Deviations from Plan

None - plan executed exactly as written.

## Known Stubs

None.

## Threat Flags

None. All files created are within the threat model scope. Message bodies implement Serializable for Jackson JSON serialization (mitigates T-02-01, T-02-02).

## Self-Check: PASSED

- CachePolicy.java: FOUND
- LocalCacheManager.java: FOUND
- MqConstants CACHE_REBUILD_TOPIC/CACHE_INVALIDATE_TOPIC: FOUND
- Commit 602f707 (Task 1): FOUND
- Commit 59c64d0 (Task 2): FOUND
- Commit 09bb426 (Task 3): FOUND
