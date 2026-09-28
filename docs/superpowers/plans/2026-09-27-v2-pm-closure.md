# Feige Campus V2 PM 审查整改收敛计划

## 目标

在 V2-only 边界内完成可在本地和代码库内完成的 P0/P1 整改、契约同步、测试与证据归档；对 Docker、真实支付/通知/对象存储、Kubernetes、灾备等必须依赖外部基础设施的项目明确记录为未验证，不伪造 GO。

## 执行批次

1. **工作树与并行整改核对**
   - 查看当前分支、差异和各并行代理状态。
   - 保留用户已有改动，不执行 reset/checkout/大范围清理。

2. **V2-only、契约、迁移和能力范围**
   - 运行 V2-only、contract sync、schema、migration、ledger、metric 和 gate runtime 门禁。
   - 若代理有新增改动，检查是否同步 OpenAPI、生成类型、前端入口和测试。

3. **前后端回归验证**
   - 运行 Admin AI SSE 定向测试、前端 bug 检查、包级类型/测试/构建。
   - 运行 Maven clean test 与 SpotBugs/CI verify；检查 skipped 与 Surefire 报告。

4. **真实环境边界验证**
   - 检查 Docker daemon、集成测试和 closure gates。
   - 对外部服务不可用项保留 BLOCKED_EXTERNAL/UNVERIFIED 证据，检查生产配置是否 fail-fast。

5. **证据与发布结论**
   - 生成或更新带时间戳、commit SHA、命令、结果和日志路径的 closure evidence。
   - 只有所有阻断条件均有真实证据才允许 GO；否则输出 NO-GO 及下一步补证清单。

## 完成判据

- 运行性 `/v1/` 命中为 0；契约、schema、migration、metric、gate runtime 门禁通过。
- Admin AI V2 SSE、断线恢复、幂等和错误态测试通过。
- 后端单测与静态检查通过，且无未审计 skipped。
- 所有无法在本机验证的真实基础设施项目被明确记录为 BLOCKED_EXTERNAL/UNVERIFIED。
- 最终报告不宣称零 Bug、行业顶级或已生产就绪，除非证据完整满足发布清单。
