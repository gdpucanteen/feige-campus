# PMX-P1-10 证据：注销后重注册（D4=保留期后允许）

- 日期：2026-11-03（复核 2026-11-06）
- 结论：**保留期匿名化释放机制在 HEAD 已实现**；本卡补一条真库验收 IT，
  证明“注销 → 保留期到期 → 匿名化 → 同手机号/同 openid 可重新注册”。

## 机制（HEAD 既有）

- 注销 `Account.markDeleted`：软删墓碑 + `retention_until`（V9），账本/审计事实继续可追溯。
- `AccountAnonymizationWorker`（每小时）→ `JooqAccountAnonymizationAdapter.anonymize`（四表同事务）：
  - `account`：展示名/手机号密文/MFA 清空，`phone_hmac_index` 换成按账号派生的 tombstone；
  - `credential`：摘要换成不可校验占位、标识密文换占位、`identifier_hmac` 换成
    `SHA-256("feige-v2:anon:credential-identifier:<accountId>:<kind>")`（确定性、跨账号不同、
    与任何真实标识的 HMAC 不同值）——**释放 uk_credential_identifier**；
  - `wechat_binding`：删行（解除=删行）——**释放 uk_wechat_openid**；
  - `mfa_enrollment_ticket`：删行。
- 注册入口 `identifierTaken` 只查 `credential.identifier_hmac`：匿名化后返回 false，
  同手机号可新建账号；旧账号墓碑保留。

## 本卡新增验收 IT

`server-v2/feige-bootstrap/src/test/java/com/feige/v2/bootstrap/identity/AccountReRegistrationAfterRetentionIT.java`
（真库 + Flyway 全量迁移）：
1. 注销前 `identifierTaken(phone)=true`；
2. 注销（retention=0）后到期扫描命中；
3. 匿名化成功；
4. `identifierTaken(phone)=false`、按手机号查不到旧凭据、`wechat_binding` 行数为 0；
5. **新账号 + 同手机号凭据真插入成功**（唯一索引释放的硬证据），随后 `identifierTaken` 再次为 true；
6. 旧账号仍是 `DELETED`，展示名/状态原因均为匿名化标记（墓碑不删）。

## 读数

- 真库 IT：`mvn -B -ntp -pl feige-bootstrap -am -Pintegration -Dtest=AccountReRegistrationAfterRetentionIT -Dsurefire.failIfNoSpecifiedTests=false -Dv2.coverage.module.skip=true test`
  → `Tests run: 1, Failures: 0, Errors: 0, Skipped: 0`（BUILD SUCCESS，Docker 29.8.0）
- 既有单测：`JooqAccountAnonymizationAdapterTest` 9/9、`AccountAnonymizationWorkerTest` 9/9
- 迁移门禁：工作树 V1..V144 连续；HEAD 链 V1..V143 连续（本卡无新迁移）

## 边界 / 未验证

- 匿名化按小时调度：保留期到期后存在最长约 1 小时 + 批处理的释放延迟（产品需在文案中说明
  “保留期届满后由系统处理”，不承诺秒级）。
- 若匿名化单账号确定性失败会进 `durable_job BLOCKED` 跳过表并计入积压读数，需人工修数后清理重放；
  该路径有既有单测，但未做真实故障注入演练。
- 微信“同 openid 登录”只验证了绑定行删除（唯一键释放）；完整微信登录 E2E 需真实 appid/secret（E3）。

## 回滚

纯测试/证据补充，无迁移、无业务代码改动（机制为 HEAD 既有）。
