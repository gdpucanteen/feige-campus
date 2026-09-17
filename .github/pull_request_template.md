# 变更说明
[描述本次PR做了什么，关联的Issue号]

## 安全检查清单

### 编译与类型安全
- [ ] `mvn clean compile` 编译通过（编译门禁）
- [ ] 无 `int`/`long`/`boolean` 等基本类型与 `null` 比较（类型安全）
- [ ] 接口中声明的所有方法都有实现类（`@Override` 检查）
- [ ] 无重复方法声明（合并冲突检查）
- [ ] 未引入新的 `as any`（前端类型安全）

### 安全规范
- [ ] 无硬编码密钥/密码/Token（密钥通过 `@Value` + 环境变量注入）
- [ ] 无 `System.out` / `System.err` / `printStackTrace`（使用 SLF4J 日志）
- [ ] 无不安全加密算法（RSA 用 OAEP，AES 用 GCM/CBC+IV，禁止 PKCS1Padding）
- [ ] 无 `SimpleDateFormat`（使用 `DateTimeFormatter` 线程安全）
- [ ] Controller 返回值是 DTO/Record，非 Entity（防止敏感字段泄露）
- [ ] userId 从 JWT 提取，不从前端参数获取（IDOR 防护）
- [ ] schoolId 从 JWT 获取，不信任前端（多租户隔离）
- [ ] 积分/余额操作使用原子 SQL `setSql("col = col + ?")`（并发安全）
- [ ] 新增 `@PostMapping` 端点有 `@RateLimit` 注解（限流防护）
- [ ] 开发工具类有 `@Profile("dev")` 或 `@ConditionalOnProperty`（生产隔离）
- [ ] XSS 过滤已覆盖（输入校验）

### 架构规范
- [ ] Controller 不直注 Mapper（分层规范）
- [ ] Redis 返回值做了 null 检查（空安全）
- [ ] 并发写操作使用 CAS WHERE 条件（并发安全）
- [ ] 重构后已清理未使用 import（重构清理）
- [ ] 新增 Service 方法有对应测试（测试覆盖）
- [ ] 测试用 `@InjectMocks` 而非手动 new（测试维护性）

## 测试验证
- [ ] 后端: `mvn test -Pci` 全部通过
- [ ] 前端: `pnpm lint --max-warnings=0` 无报错
- [ ] 前端: `pnpm type-check` 无报错
- [ ] 前端: `pnpm build` 构建成功
