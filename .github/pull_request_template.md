# 变更说明
[描述本次PR做了什么，关联的Issue号]

## 安全检查清单
- [ ] 未引入新的 `as any`（类型安全）
- [ ] Controller 不直注 Mapper（分层规范）
- [ ] Redis返回值做了 null 检查（空安全）
- [ ] 并发写操作使用 CAS WHERE条件（并发安全）
- [ ] 重构后已清理未使用import（重构清理）
- [ ] 新增Service方法有对应测试（测试覆盖）
- [ ] 测试用@InjectMocks而非手动new（测试维护性）
- [ ] 无硬编码密码/密钥（安全）
- [ ] XSS过滤已覆盖（输入校验）
- [ ] schoolId从JWT获取不信任前端（越权防护）

## 测试验证
- [ ] 后端: `mvn test -Pci` 全部通过
- [ ] 前端: `pnpm lint --max-warnings=0` 无报错
- [ ] 前端: `pnpm type-check` 无报错
- [ ] 前端: `pnpm build` 构建成功
