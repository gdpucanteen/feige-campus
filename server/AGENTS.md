# 后端开发指引 — server/

## 模块结构

```
server/
├── feige-common/    ← 通用基础 (安全/异常/工具/事件/配置)
├── feige-api/       ← API 接口定义 (跨模块共享的接口)
├── feige-service/   ← 核心业务逻辑 (领域驱动)
├── feige-web/       ← Web 层 (Controller/安全过滤/WebSocket)
└── feige-gateway/   ← 网关 (路由/鉴权/限流)
```

**依赖关系：** feige-web → feige-service → feige-common; feige-api 被 web 和 service 共享; feige-gateway 独立运行。

## 构建命令

```bash
# 在 server/ 目录下执行
mvn clean compile                    # 编译
mvn test                             # 单元测试 (默认排除 integration 标签)
mvn test -Dgroups=integration        # 仅集成测试
mvn test -Dsurefire.excludedGroups=  # 运行所有测试
mvn spring-boot:run -pl feige-web   # 启动 Web 模块 (端口 8082)
mvn spotbugs:check -Pci             # 静态分析
mvn dependency-check:check          # 依赖漏洞扫描
mvn clean package -DskipTests       # 打包
```

## 领域模块 (feige-service)

feige-service 采用领域驱动设计，每个领域包含完整的分层：

| 领域 | 职责 |
|------|------|
| `content/` | 内容发布、评论、点赞、收藏、热帖 |
| `user/` | 用户注册/登录、VIP、签到、关注、短信 |
| `payment/` | 支付、钱包、退款、提现 |
| `social/` | 聊天、派对、打卡、抽奖、盲盒、七日情侣 |
| `errand/` | 跑腿订单、骑手管理 |
| `course/` | 课程表、教务系统导入 |
| `operation/` | 运营：公告、页面模板、提醒 |
| `rating/` | 评价、评分 |
| `trade/` | 二手交易、积分兑换 |
| `ai/` | AI 内容审核、Token 管理、Coze 集成 |

每个领域的标准结构：
```
domain/<领域>/
├── entity/        ← 实体类 (对应数据库表)
├── mapper/        ← MyBatis-Plus Mapper 接口
├── service/       ← Service 接口
│   └── impl/      ← Service 实现
└── dto/           ← 领域内 DTO (可选)
```

## 关键编码约定

### 并发安全 (重要)

```java
// ✅ 正确: CAS 原子更新
LambdaUpdateWrapper<PayRecord> wrapper = new LambdaUpdateWrapper<>();
wrapper.eq(PayRecord::getId, id)
       .eq(PayRecord::getState, "PAYING");  // CAS 条件
payRecordMapper.update(record, wrapper);

// ❌ 错误: read-modify-write 竞态
PayRecord record = mapper.selectById(id);
record.setState("PAID");
mapper.updateById(record);  // 无 CAS，并发不安全
```

- 所有状态切换必须使用 CAS (WHERE state=旧值)
- 计数操作使用 SQL 原子 UPDATE (SET count = count + 1)
- Redis + DB 双写时添加 @Transactional
- 并发插入使用 DuplicateKeyException 捕获

### 安全规范

```java
// ✅ Controller 使用 DTO 接收参数
public CommonResult<?> publish(@Valid @RequestBody ContentPublishDTO dto) {
    // 服务端赋值，不信任客户端字段
    content.setUserId(SecurityUtils.getCurrentUserId());
}

// ❌ 直接绑定实体 (Mass Assignment 漏洞)
public CommonResult<?> publish(@RequestBody Content content) { ... }
```

- 管理端接口添加 `requireAdmin()` 权限校验
- 密码使用 BCrypt（`PasswordUtils`），不使用 MD5
- JWT 解析使用 `SecurityUtils.getCurrentUserId()`
- 限流使用 `@RateLimit` 注解

### 统一返回格式

```java
// 成功
return CommonResult.success(data);

// 失败
return CommonResult.fail(ErrorCode.NOT_FOUND, "资源不存在");

// 分页
return CommonResult.success(pageResult);
```

### 异常处理

- 业务异常使用 `ErrorCode` 枚举
- 全局异常由 `GlobalExceptionHandler` 统一捕获
- 不要在 Controller 中吞掉异常

### 数据库

- ORM 使用 MyBatis-Plus 3.5
- 实体类继承 `BaseEntity`（含 id, createTime, updateTime, isDeleted）
- Mapper 继承 `BaseMapper<T>`
- 软删除字段：`is_deleted` (0=正常, 1=已删除)
- 时间字段统一使用 `LocalDateTime`

## 测试约定

```bash
# 单元测试命名: <被测类名>Test.java
# 位置: src/test/java/com/feige/...
# 框架: JUnit 5 + Mockito

# 集成测试添加标签
@Tag("integration")
class PaymentIntegrationTest { ... }
```

- Surefire 默认排除 `integration` 标签
- CI 通过 `-Dsurefire.excludedGroups=` 覆盖运行全部

## 配置文件

- `application.yml` — 主配置
- `application-dev.yml` — 开发环境
- `application-prod.yml` — 生产环境
- 敏感配置通过环境变量注入，不硬编码
