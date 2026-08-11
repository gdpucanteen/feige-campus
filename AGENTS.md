# 肥哥校园 (Feige Campus) — AI 代理指引

## 项目概览

肥哥校园是一个全栈校园社区系统，采用前后端分离架构。

**技术栈：**
- 后端：Java 21 + Spring Boot 3.5 + MyBatis-Plus 3.5
- 前端-小程序：Taro 4.2 + Vue3 + TypeScript
- 前端-管理后台：Vue3 + Element Plus 2.9 + Vite 6
- 数据库：MySQL 8.4 + Redis 7.4 + Elasticsearch 8.17
- 部署：Docker Compose + Nginx

## 项目结构

```
feige-campus/
├── server/              ← 后端 (Maven 多模块)
│   ├── feige-common/    ← 通用模块 (安全/异常/工具/配置)
│   ├── feige-api/       ← API 接口定义
│   ├── feige-service/   ← 业务逻辑 (Entity/Mapper/Service)
│   ├── feige-web/       ← Web 层 (Controller/Security/Config)
│   └── feige-gateway/   ← 网关模块
├── apps/
│   ├── mini-program/    ← 小程序 (@feige/mini-program)
│   └── admin/           ← 管理后台 (@feige/admin)
├── packages/            ← 共享包 (pnpm workspace)
│   ├── i18n/           ← 国际化
│   ├── page-renderer-schema/  ← 页面渲染 schema
│   ├── shared-types/   ← 共享类型定义
│   └── ui/             ← 共享 UI 组件
├── docker/             ← Docker 配置和中间件
├── k8s/                ← Kubernetes 部署配置
└── docs/               ← 项目文档
```

## 构建和运行命令

### 前端 (pnpm + turbo)

```bash
# 安装依赖
pnpm install

# 开发模式
pnpm dev              # 启动所有前端应用
pnpm dev:admin        # 仅管理后台 → http://localhost:3100
pnpm dev:mini         # 仅小程序 → 微信开发者工具

# 构建
pnpm build            # 构建所有前端
pnpm build:admin      # 仅管理后台
pnpm build:mini       # 仅小程序

# 代码质量
pnpm lint             # ESLint 检查并自动修复
pnpm type-check       # TypeScript 类型检查
pnpm format           # Prettier 格式化

# 测试
pnpm test             # 运行测试 (在对应 apps/packages 中)
```

### 后端 (Maven)

```bash
cd server

# 编译
mvn clean compile

# 运行测试
mvn test                          # 单元测试
mvn test -Dgroups=integration     # 集成测试
mvn test -Dsurefire.excludedGroups=  # 运行所有测试

# 启动
mvn spring-boot:run               # 默认端口 8082

# 代码质量
mvn spotbugs:check -Pci           # SpotBugs 静态分析
mvn dependency-check:check        # 依赖漏洞检查

# 打包
mvn clean package -DskipTests
```

### Docker 部署

```bash
# 开发环境 (仅中间件)
docker compose up -d mysql redis elasticsearch

# 完整部署
cp .env.example .env              # 配置环境变量
docker compose up -d              # 启动所有服务
```

## 模块职责

### 后端模块

**feige-common (通用模块)**
- 安全工具：JwtUtils, RsaUtils, SecurityUtils
- 异常处理：GlobalExceptionHandler, ErrorCode
- 通用工具：MessageUtils, PasswordUtils
- 事件定义：ClockInPaymentEvent, ScoreRedeemEvent

**feige-service (业务模块)**
- 领域模型：content, user, payment, social, errand, course, operation, rating, trade, ai
- 每个领域包含：entity/, mapper/, service/, service/impl/
- 消息队列：mq/ (PaymentCallbackConsumer, EsIndexConsumer)
- 分布式事务：saga/ (SagaOrchestrator, ErrandOrderSaga)
- 分库分表：sharding/

**feige-web (Web 层)**
- 控制器：controller/ (按业务领域划分)
- 安全过滤：security/ (JwtAuthenticationFilter, RateLimitAspect)
- WebSocket：ws/ (ChatWebSocketHandler, RemindWebSocketHandler)
- DTO/VO：dto/, vo/

### 前端模块

**apps/admin (管理后台)**
- Vue3 + Element Plus + Pinia
- 路由：router/
- 状态管理：stores/
- API 层：api/
- 视图：views/ (按功能模块划分)

**apps/mini-program (小程序)**
- Taro 4.2 + Vue3 + Pinia
- 分包结构：package_*/ (package_ai, package_errand, package_trade 等)
- 主包页面：pages/
- 组件：components/
- API 层：services/api/

## 关键约定

### 后端约定

1. **并发安全**
   - 使用 CAS (Compare-And-Swap) 防止并发竞态
   - 关键操作添加 @Transactional
   - Redis + DB 双写时注意原子性

2. **安全规范**
   - 所有金额计算使用 BigDecimal
   - 敏感操作添加权限校验 (requireAdmin)
   - 使用 DTO 接收参数，避免 Mass Assignment
   - 密码使用 BCrypt，不使用 MD5

3. **API 规范**
   - RESTful 风格
   - 统一返回 CommonResult<T>
   - 错误码使用 ErrorCode 枚举
   - 限流使用 @RateLimit 注解

4. **数据库**
   - MyBatis-Plus 作为 ORM
   - 主键使用雪花算法或自增
   - 软删除使用 is_deleted 字段
   - 时间字段使用 LocalDateTime

### 前端约定

1. **TypeScript**
   - 严格模式
   - 使用接口定义类型
   - 避免 any，使用 unknown 或具体类型

2. **Vue3 组合式 API**
   - 使用 `<script setup lang="ts">`
   - 响应式数据使用 ref/reactive
   - 生命周期钩子：onMounted, onUnmounted 等

3. **样式**
   - UnoCSS (原子化 CSS)
   - 避免内联样式
   - 使用 CSS 变量定义主题

4. **API 调用**
   - 统一在 api/ 或 services/api/ 中定义
   - 使用 axios 实例，配置拦截器
   - 错误统一处理

## 测试策略

### 后端测试
- 单元测试：*Test.java (JUnit 5)
- 集成测试：添加 @Tag("integration")
- 测试文件位于 src/test/java/

### 前端测试
- 单元测试：*.spec.ts (Vitest)
- E2E 测试：e2e/*.spec.ts (Playwright，仅 admin)
- 测试文件与源文件同目录或 tests/ 目录

## 环境变量

开发环境使用 .env.example 作为模板，生产环境必须配置：
- MYSQL_ROOT_PASSWORD
- FEIGE_APP_PASSWORD
- JWT 密钥
- Redis 密码
- 微信支付配置

## 常见问题

**Q: 后端启动失败？**
- 检查 MySQL/Redis 是否启动
- 检查端口 8082 是否被占用
- 查看 server/logs/ 日志

**Q: 前端依赖安装失败？**
- 使用 pnpm，不要使用 npm/yarn
- 清除缓存：pnpm store prune
- 重新安装：rm -rf node_modules && pnpm install

**Q: 小程序无法预览？**
- 确保使用微信开发者工具
- 检查 AppID 配置
- 构建命令：pnpm dev:mini

## 相关文档

- [README.md](./README.md) — 项目介绍和快速开始
- [交接文档.md](./交接文档.md) — 完整项目交接文档
- [docs/](./docs/) — 架构文档和审计报告
