---
phase: 02-cache-resilience-hardening
plan: 02
subsystem: cache
tags: [cache-facade, rocketmq, cache-rebuild, cache-invalidate, transaction-synchronization, delayed-double-delete]
dependency_graph:
  requires: [02-01-cache-policy-mq-infrastructure]
  provides: [CacheFacade, CacheRebuildListener, CacheInvalidateListener, TransactionSynchronization invalidation]
  affects: [ShopServiceImpl, CacheUtils]
tech_stack:
  added: [RocketMQ Spring Boot Starter 2.2.3, syncSendDelayTimeSeconds for delayed messages]
  patterns: [Facade pattern for unified cache access, MQ-based async rebuild, TransactionSynchronization for post-commit invalidation]
key_files:
  created:
    - NoteFromVisit/src/main/java/com/sengang/config/RocketMqConfig.java
    - NoteFromVisit/src/main/java/com/sengang/utils/CacheFacade.java
    - NoteFromVisit/src/main/java/com/sengang/listener/CacheRebuildListener.java
    - NoteFromVisit/src/main/java/com/sengang/listener/CacheInvalidateListener.java
  modified:
    - NoteFromVisit/pom.xml
    - NoteFromVisit/src/main/resources/application.yaml
    - NoteFromVisit/src/main/java/com/sengang/utils/CacheUtils.java
    - NoteFromVisit/src/main/java/com/sengang/service/impl/ShopServiceImpl.java
decisions:
  - CacheFacade 作为统一缓存执行器，封装逻辑过期读取链路和延迟双删更新链路
  - CacheRebuildListener 使用 Redisson 分布式锁 + Watchdog (leaseTime=-1) 保证重建互斥
  - CacheInvalidateListener 使用 BROADCASTING 消息模式，确保所有实例收到失效广播
  - 延迟双删使用 RocketMQ syncSendDelayTimeSeconds(5s) 实现第二次删除
  - updateShop 使用 TransactionSynchronizationManager 在事务提交后执行缓存失效
  - CacheUtils 中旧方法标记 @Deprecated，CACHE_REBUILD_EXECUTOR 线程池已删除
  - Lombok 升级到 1.18.34 以支持 Java 17+ 编译
metrics:
  duration: 480s
  completed: "2026-04-19"
  tasks_completed: 2
  files_created: 4
  files_modified: 4
---

# Phase 2 Plan 02: CacheFacade and MQ Consumers Summary

实现逻辑过期读取链路（MQ 触发重建 + Redisson 锁）和延迟双删更新链路（事务后失效 + MQ 广播）

## Tasks Completed

| Task | Name | Commit | Key Files |
|------|------|--------|-----------|
| 1 | 创建 CacheFacade 统一执行器与 MQ 消费者 | e8b511d | CacheFacade.java, CacheRebuildListener.java, CacheInvalidateListener.java, RocketMqConfig.java, pom.xml, application.yaml |
| 2 | 重构读取链路与更新链路 | b7166ad | CacheUtils.java, ShopServiceImpl.java |

## Verification Results

- `mvn -q compile` (Java 17): PASSED
- CacheFacade.java contains getWithLogicalExpire: CONFIRMED (line 56)
- CacheFacade.java contains invalidateAfterCommit: CONFIRMED (line 150)
- CacheRebuildListener uses @RocketMQMessageListener: CONFIRMED (line 33)
- CacheRebuildListener uses RedissonClient: CONFIRMED (line 14, 41)
- CacheInvalidateListener uses BROADCASTING: CONFIRMED (line 30)
- CacheInvalidateListener calls shopLocalCache.evict: CONFIRMED (line 46)
- ShopServiceImpl uses TransactionSynchronizationManager: CONFIRMED (line 27, 144)
- ShopServiceImpl uses CacheFacade: CONFIRMED (line 52, 66, 148)
- CacheUtils @Deprecated annotations: CONFIRMED (lines 123, 168, 182)

## Decisions Made

1. **CacheFacade 作为统一执行器**: 封装 getWithLogicalExpire（逻辑过期读取）和 invalidateAfterCommit（延迟双删失效），简化 Service 层调用

2. **Redisson 锁 + Watchdog**: CacheRebuildListener 使用 `lock.tryLock(waitTime, -1, TimeUnit.SECONDS)`，leaseTime=-1 启用 Watchdog 自动续期，避免长事务导致锁提前释放 (D-03)

3. **RocketMQ BROADCASTING 模式**: CacheInvalidateListener 使用广播消息模式，确保所有集群实例都能收到失效消息并清理本地缓存 (D-08)

4. **syncSendDelayTimeSeconds 替代 delayLevel**: RocketMQ Spring Boot Starter 2.2.3 使用 `syncSendDelayTimeSeconds(destination, message, 5)` 发送 5 秒延迟消息，而非 `setDelayLevel`

5. **TransactionSynchronizationManager**: updateShop 在事务提交后通过 `afterCommit()` 回调执行缓存失效，保证 DB 更新成功后才删除缓存 (D-07)

6. **Deprecated 标记**: CacheUtils 中的 queryWithLogicalExpire、tryLock、unLock 方法标记 @Deprecated，指引后续迁移到 CacheFacade

7. **Lombok 1.18.34 升级**: 原有 Lombok 1.18.32 在 Java 21 上有兼容性问题，升级到 1.18.34 并使用 Java 17 编译解决

## Deviations from Plan

### Auto-fixed Issues

**1. [Rule 1 - Bug] 修复 Redisson tryLock 方法签名**
- **Found during:** Task 1 编译阶段
- **Issue:** 计划中使用 `tryLock(waitTime, TimeUnit, leaseTime, TimeUnit)` 四参数形式，但 Redisson RLock 只有 `tryLock(long waitTime, long leaseTime, TimeUnit unit)` 三参数形式
- **Fix:** 修改为 `lock.tryLock(LOCK_CACHE_REBUILD_WAIT_TIME, LOCK_CACHE_REBUILD_LEASE_TIME, TimeUnit.SECONDS)`
- **Files modified:** CacheRebuildListener.java
- **Commit:** e8b511d

**2. [Rule 1 - Bug] 修复 RocketMQ 延迟消息 API**
- **Found during:** Task 1 编译阶段
- **Issue:** 计划中使用 `MessageBuilder.setDelayLevel(2)`，但 Spring Messaging 的 MessageBuilder 不支持此方法。RocketMQ Spring 2.2.3 使用 `syncSendDelayTimeSeconds`
- **Fix:** 改用 `rocketMQTemplate.syncSendDelayTimeSeconds(destination, message, 5)` 发送 5 秒延迟消息
- **Files modified:** CacheFacade.java
- **Commit:** e8b511d

**3. [Rule 3 - Blocking] Java 21 + Lombok 兼容性问题**
- **Found during:** Task 1 编译阶段
- **Issue:** Maven 使用 Java 21 运行时报 `java.lang.ExceptionInInitializerError: com.sun.tools.javac.code.TypeTag :: UNKNOWN`
- **Fix:** 升级 Lombok 到 1.18.34，并使用 Java 17 (`JAVA_HOME` 设置) 进行编译
- **Files modified:** pom.xml
- **Commit:** e8b511d

## Known Stubs

None.

## Threat Flags

None. All files created are within the threat model scope. CacheInvalidateMessage/CacheRebuildMessage use Jackson JSON serialization (mitigates T-02-05). Redisson lock prevents rebuild storm (mitigates T-02-06).

## Self-Check: PASSED

- CacheFacade.java: FOUND
- CacheRebuildListener.java: FOUND
- CacheInvalidateListener.java: FOUND
- RocketMqConfig.java: FOUND
- Commit e8b511d (Task 1): FOUND
- Commit b7166ad (Task 2): FOUND
- ShopServiceImpl TransactionSynchronizationManager: FOUND