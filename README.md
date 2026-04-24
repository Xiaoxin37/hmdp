# 黑马点评（HMDP）

黑马点评是一个基于 Spring Boot 的本地生活点评项目，覆盖用户登录、商户浏览、店铺缓存、优惠券秒杀、异步下单、达人探店、点赞排行、关注关系等典型业务场景。项目包含后端服务、前端静态页面、Nginx 配置、数据库初始化脚本，以及本地开发用的 Docker 依赖编排。

## 项目结构

```text
.
├── NoteFromVisit/                 # Spring Boot 后端服务
│   ├── src/main/java/com/sengang  # 业务代码
│   ├── src/main/resources         # 配置、Mapper、SQL、Lua 脚本
│   └── pom.xml                    # Maven 构建配置
├── nginx-1.18.0/html/hmdp         # 前端静态页面与资源
├── docker/                        # MySQL、Redis、RocketMQ 本地依赖
├── .planning/                     # 项目迭代与验证记录
└── README.md
```

## 技术栈

- 后端：Spring Boot 2.3、Spring MVC、MyBatis-Plus、Lombok
- 数据存储：MySQL、Redis
- 消息队列：RocketMQ
- 缓存与并发：Redis、Lua、Redisson、Caffeine、本地缓存
- 鉴权：JWT、登录拦截器、Token 刷新
- 测试：JUnit、Spring Boot Test、Testcontainers、Embedded Redis
- 前端与代理：Vue 静态页面、Nginx
- 工具库：Hutool、Jackson、jjwt

## 核心功能

- 短信验证码登录、JWT 签发、登录态刷新与拦截器鉴权
- 店铺类型、店铺详情、附近商铺查询和商户地理位置能力
- 商户缓存预热、缓存空值、随机 TTL、逻辑过期与缓存击穿防护
- 优惠券秒杀、Lua 原子校验、库存扣减、一人一单与幂等控制
- Redis 分布式锁、RocketMQ 异步下单和订单消费
- 达人探店、点赞、点赞排行榜、关注、共同关注和 Feed 流
- 数据库与缓存一致性策略封装，以及高并发场景验证用例

## 环境要求

- JDK 8
- Maven 3.6+
- Docker / Docker Compose（用于快速启动 MySQL、Redis、RocketMQ）
- Nginx（仓库内已包含一份 Nginx 1.18.0 示例目录）

## 快速启动

### 1. 启动基础依赖

```bash
cd docker
docker compose up -d
```

默认会启动：

- MySQL：`localhost:3306`，数据库 `hmdp`，root 密码 `123456`
- Redis：`localhost:6379`，密码 `123456`
- RocketMQ NameServer：`localhost:9876`
- RocketMQ Broker：`localhost:10911`

### 2. 初始化数据库

将 `NoteFromVisit/src/main/resources/db/hmdp.sql` 导入本地 MySQL：

```bash
mysql -uroot -p123456 hmdp < NoteFromVisit/src/main/resources/db/hmdp.sql
```

### 3. 启动后端服务

```bash
cd NoteFromVisit
./mvnw spring-boot:run -Dspring-boot.run.profiles=local
```

如果本地没有 Maven Wrapper，可使用：

```bash
mvn spring-boot:run -Dspring-boot.run.profiles=local
```

后端默认端口为 `8081`。

### 4. 访问前端页面

前端静态页面位于 `nginx-1.18.0/html/hmdp`。可使用仓库内 Nginx 配置运行，也可以直接通过任意静态文件服务器托管该目录。

常用入口：

- 首页：`nginx-1.18.0/html/hmdp/index.html`
- 登录页：`nginx-1.18.0/html/hmdp/login.html`
- 商铺列表：`nginx-1.18.0/html/hmdp/shop-list.html`

## 配置说明

主配置文件：`NoteFromVisit/src/main/resources/application.yaml`

本地配置文件：

- `NoteFromVisit/src/main/resources/application-local.yaml`
- `NoteFromVisit/src/main/resources/application-dev.yaml`

关键配置项：

- `hm.db.host`：MySQL 地址
- `hm.db.pw`：MySQL root 密码
- `spring.redis.host` / `spring.redis.password`：Redis 地址与密码
- `rocketmq.name-server`：RocketMQ NameServer 地址
- `jwt.token.tokenExpiration`：JWT 有效时间
- `jwt.token.tokenSignKey`：JWT 签名密钥

## 测试

在后端目录执行：

```bash
cd NoteFromVisit
mvn test
```

项目包含缓存、秒杀、幂等、消息消费、集成场景和吞吐验证相关测试。部分集成测试依赖本地 Redis、MySQL、RocketMQ 或 Docker 环境，请先确认基础依赖已启动。

## 关键实现点

- 使用 Redis + JWT 解决集群模式下 Session 共享问题
- 使用 Cache Aside、缓存空值、随机 TTL、逻辑过期处理缓存一致性和缓存风险
- 使用 Lua 脚本保证秒杀资格校验与库存预扣减的原子性
- 使用 Redisson / Redis 分布式锁保证一人一单并发安全
- 使用 RocketMQ 将秒杀下单链路异步化，削峰填谷
- 使用 ZSet 实现点赞排行，使用 Set 实现关注与共同关注
- 使用 Caffeine 封装本地缓存，提升热点数据读取效率

## 许可证

本项目遵循仓库中的 `LICENSE` 许可协议。
