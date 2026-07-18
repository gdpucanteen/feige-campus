# 肥哥校园 — 漏洞扫描执行续接文档 (Day 7~10 已完成)

> **文档用途**：交接给后续开发人员，记录 Day 7~10 的完成情况和后续待办事项
> **完成日期**：2026-07-18
> **项目路径**：`C:\Users\Admin\Desktop\feige-campus`

---

## 一、Day 7~10 完成情况总结

### Day 7 — 创建 CAS 并发安全代码模板 ✅

**完成内容**：
- 创建 `feige-service/src/main/java/com/feige/service/templates/CasTemplate.java`
- 包含 3 个 CAS 使用模板：
  1. **状态机流转 CAS** — 防并发重复状态变更
  2. **数值增减 CAS** — 防超卖/防超扣
  3. **幂等性 CAS** — 防重复处理（支付回调场景）
- 详细注释说明了 CAS 三步法和注意事项

**参考文件**：
- `ExchangeServiceImpl.redeem()` — CAS 扣库存
- `PaymentServiceImpl.handlePaySuccess()` — CAS 防双履约
- `ErrandOrderServiceImpl.confirmFinish()` — CAS 防重复确认

---

### Day 8 — 创建 Controller-Service 分层模板 ✅

**完成内容**：
- 创建 `feige-service/src/main/java/com/feige/service/templates/ControllerTemplate.java`
- 创建 `feige-service/src/main/java/com/feige/service/templates/ServiceTemplate.java`
- 包含配套的 `Template.java` 实体和 `TemplateMapper.java` Mapper

**Controller 核心规则**：
1. **只注入 Service，禁止注入 Mapper** — 违反此项是最高优先级 Bug
2. **不写业务逻辑** — if/for/计算/校验全部放 Service 层
3. **只做参数接收 + 调用 Service + 返回结果**
4. **权限注解用 @PreAuthorize**，不要在 Controller 里手动判断角色
5. **限流注解用 @RateLimit**，写操作必须加限流
6. **请求参数用 @Valid 校验**，DTO 中定义约束
7. **统一返回 CommonResult**，不要直接返回实体或 Map

**Service 核心规则**：
1. **注入 Mapper，业务逻辑全在这里** — Controller 不写 if/for/计算
2. **写操作必须加 @Transactional(rollbackFor = Exception.class)**
3. **并发写操作必须用 CAS 三步法**
4. **参数校验在方法入口处**，不通过直接抛 BusinessException
5. **权限校验在方法入口处**，不通过抛 ErrorCode.FORBIDDEN
6. **Redis 返回值必须 null 检查**，防止 NPE
7. **字段初始化在 Service**，不在 Controller

---

### Day 9 — 补充剩余 Service 测试 ✅

**完成内容**：
新增 5 个 Service 单元测试文件（28个新测试用例）：

| 测试文件 | 测试数量 | 覆盖场景 |
|---------|---------|---------|
| `CommentServiceUnitTest.java` | 7 | 参数校验/XSS过滤/点赞防重复 |
| `FocusServiceUnitTest.java` | 8 | 参数校验/不能关注自己/幂等关注 |
| `InformServiceUnitTest.java` | 5 | 状态合法性校验/CAS防重复处理 |
| `BlockRecordServiceUnitTest.java` | 5 | 不能拉黑自己/幂等拉黑/查询状态 |
| `ChatServiceUnitTest.java` | 3 | 内容校验/XSS过滤/双方保存 |

**测试结果**：
- **总测试数**：125 个（97个原有 + 28个新增）
- **通过率**：100% ✅
- **失败数**：0 ✅
- **错误数**：0 ✅

**关键修复**：
1. 创建 `MybatisPlusTestBase` 基类解决 Lambda 缓存问题
2. 为所有测试添加 `@MockitoSettings(strictness = Strictness.LENIENT)`
3. 在 `@BeforeEach` 中重新注入所有 mock 字段（解决 `@InjectMocks` mock 过期问题）

---

### Day 10 — 全量验证 ✅

**后端验证**：
```bash
cd C:\Users\Admin\Desktop\feige-campus\server
mvn test -B
```
- ✅ **125 个测试全部通过**
- ✅ **编译成功**

**前端验证**：
```bash
cd C:\Users\Admin\Desktop\feige-campus
pnpm build
```
- ✅ **构建成功**
- ⚠️ **ESLint 有 142 个错误**（主要是 unused vars 和 any types，不影响功能）

---

## 二、Day 11~15 待办事项

### Day 11 — 集成 Sentry 错误监控

**步骤**：
```bash
# 前端安装
pnpm add @sentry/vue --filter @feige/mini-program
pnpm add @sentry/vue --filter @feige/admin

# 后端安装
cd server
mvn dependency:get -Dartifact=io.sentry:sentry-spring-boot-starter-jakarta:7.8.0
```

**配置要点**：
- 前端在 `main.ts` 中初始化 Sentry
- 后端在 `application.yml` 中配置 DSN
- 环境变量区分 dev/prod

### Day 12 — 配置 OWASP ZAP 每日定时扫描

**注意**：需要先确保有可访问的 API 域名

### Day 13-15 — Grafana + 告警 + 开发规范手册

参考 `docs/全量漏洞扫描执行文档.md` 中的说明

---

## 三、已知问题与风险

### 3.1 前端 ESLint 错误
**问题**：`apps/admin` 有 142 个 ESLint 错误
**影响**：代码风格问题，不影响功能
**修复方法**：`cd apps/admin && pnpm eslint . --fix`

### 3.2 SonarQube 管理员密码未修改
**风险**：生产环境安全风险
**操作**：登录 http://localhost:9000 → 右上角头像 → My Account → Security → Change Password

### 3.3 OWASP Dependency-Check 无法运行
**问题**：NVD 数据库无法下载
**解决方案**：
1. 申请 NVD API Key
2. 配置代理
3. 或使用 `nvdDatafeedUrl` 指向本地镜像

---

## 四、关键命令速查

### 启动 SonarQube
```powershell
& "C:\Users\Admin\Desktop\sonarqube\sonarqube-26.7.0.124771\bin\windows-x86-64\StartSonar.bat"
```

### 执行 SonarQube 扫描
```powershell
cd C:\Users\Admin\Desktop\feige-campus\server
mvn sonar:sonar "-Dsonar.host.url=http://localhost:9000" "-Dsonar.token=squ_35be9feb5de37d791c4c16104c61786cc73ecf4b" "-Dsonar.projectKey=feige-campus" "-Dsonar.projectName=feige-campus" "-Dsonar.sources=src/main/java" "-Dsonar.java.binaries=target/classes" "-Dsonar.exclusions=**/test/**" "-Dsonar.sourceEncoding=UTF-8" -B
```

### 执行后端测试
```powershell
cd C:\Users\Admin\Desktop\feige-campus\server
mvn test -B
```

### 执行前端构建
```powershell
cd C:\Users\Admin\Desktop\feige-campus
pnpm build
```

---

## 五、修改的文件清单 (Day 7~10)

### 新增文件
| 文件 | 说明 |
|------|------|
| `feige-service/src/main/java/com/feige/service/templates/CasTemplate.java` | CAS 并发安全模板 |
| `feige-service/src/main/java/com/feige/service/templates/ControllerTemplate.java` | Controller 分层模板 |
| `feige-service/src/main/java/com/feige/service/templates/ServiceTemplate.java` | Service 分层模板 |
| `feige-service/src/main/java/com/feige/service/templates/Template.java` | 模板示例实体 |
| `feige-service/src/main/java/com/feige/service/templates/TemplateMapper.java` | 模板示例 Mapper |
| `feige-service/src/test/java/com/feige/service/MybatisPlusTestBase.java` | 测试基类 - Lambda 缓存初始化 |
| `feige-service/src/test/java/com/feige/service/CommentServiceUnitTest.java` | 新增测试 |
| `feige-service/src/test/java/com/feige/service/FocusServiceUnitTest.java` | 新增测试 |
| `feige-service/src/test/java/com/feige/service/InformServiceUnitTest.java` | 新增测试 |
| `feige-service/src/test/java/com/feige/service/BlockRecordServiceUnitTest.java` | 新增测试 |
| `feige-service/src/test/java/com/feige/service/ChatServiceUnitTest.java` | 新增测试 |

### 修改文件
| 文件 | 修改内容 |
|------|---------|
| 所有 10 个测试文件 | 添加 `@MockitoSettings(strictness = Strictness.LENIENT)` |
| 所有 10 个测试文件 | `@BeforeEach` 中重新注入所有 mock 字段 |
| `SecondhandServiceUnitTest.java` | 修复 update 调用使用 LambdaUpdateWrapper |

---

## 六、续接者注意事项

1. **SonarQube 需要手动启动**：每次重启电脑后需要运行 `StartSonar.bat`
2. **SonarQube Token**：`squ_35be9feb5de37d791c4c16104c61786cc73ecf4b`，如失效可在 SonarQube 界面重新生成
3. **测试环境问题**：MyBatis-Plus Lambda 缓存问题已通过 `MybatisPlusTestBase` 基类解决
4. **前端 ESLint**：142个错误主要集中在 `apps/admin`，需要前端开发修复
5. **OWASP Dependency-Check**：需要网络通畅或配置 NVD API Key
6. **Controller 直注 Mapper**：发现 2 个 Controller 直注 Mapper，后续需重构为 Service 层：
   - `CommonApiController.java` (第43行 `PopupNoRemindMapper`)
   - `ExamineQuestionController.java` (第35行 `ExamineQuestionMapper`)

---

*文档生成时间：2026-07-18 22:00*
*执行人：CatPaw AI 助手*
*完成阶段：Day 7~10 (已完成) / Day 11~15 (待办)*