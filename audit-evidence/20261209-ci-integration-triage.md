# V2 CI 集成失败修复记录（2026-12-09）

基线：`f01382c02`；失败运行：[48065336595](https://github.com/gdpucanteen/feige-campus/actions/runs/48065336595)。原集成报告为 800 tests / 5 failures / 5 errors / 0 skipped。本记录仅描述本轮 CI 修复，不代表 staging 或生产验收。

## 已确认根因和修复

| 范围 | 原因 | 修复 |
| --- | --- | --- |
| MinIO 相关 5 个错误 | `minio/minio` 的固定 release 与 latest 镜像拉取被 registry 拒绝；3 个 Spring 上下文错误的最深 cause 同样是拉镜像失败 | CI 从官方 GitHub Release 下载原版本 MinIO 及固定版本 mc，校验固定 SHA256 后构建本地测试镜像；保留现有测试引用标签；构建后真实验证 health、S3 读写和 mc 管理操作 |
| ErrandHandoffAtomicityIT | 取货先提交、交接随后读取时两步均可合法成功；原 XOR 误判。另外取货 CAS 正常落败被写成 AssertionError | 按两步各自结果严格核对订单状态、骑手、定位、交接记录；保留确认与撤回的 XOR；CAS 落败按并发冲突处理；增加确定性先取货后交接用例；测试结束关闭自身 Hikari pool |
| ErrandFinancialFactsHttpIT | 共享学校访问策略版本已推进，测试仍固定使用 1/0/1 | 处分回归使用独占学校 7307；读取 workspace 当前版本，使用 SAVE 返回的 draftVersion 发布；对应账本、订单种子使用同一学校 |
| ErrandWithdrawalDisabledHttpIT | 把同校其它用例历史 WITHDRAWAL 记录误判为本次请求新增 | 比较本次拒绝请求前后记录数不变，继续断言当前骑手钱包没有开户 |
| V2MoneyE2EIT | worker 全局按 run_after/id 领取；固定 50 条批次被历史积压占满，目标任务仍 READY | 仅将本次充值任务的 run_after 置于队首，真实 worker 领取 1 条，继续严格验证本次任务 RETRY、attempts、last_error 及关单任务未领取 |
| V2RecoveryCaptchaE2EIT | UTC JVM 配合 Asia/Shanghai 连接时，直接 JDBC LocalDateTime 种子经生产仓储读取后提前 28800 秒；验证码被当作过期 | 通过真实 CaptchaStore 写入已知答案种子，使用与生产相同的时间绑定路径；保留验证码消费、登录、找回全链断言 |

验证码对照使用真实 MySQL：原测试 UTC 下复现 1 failure；直接 LocalDateTime 种子读写偏差 -28800 秒，生产 CaptchaStore 和 Timestamp 种子偏差 0；Asia/Shanghai 下三种路径均偏差 0。修复后的 UTC 全链 1 test / 0 failures / 0 errors / 0 skipped，BUILD SUCCESS。

## 验证边界

- 第一批定向集成：ErrandFinancialFactsHttpIT 10 项、ErrandWithdrawalDisabledHttpIT 1 项、V2MoneyE2EIT 6 项，共 17 项，0 failures / 0 errors / 0 skipped。该选择性命令末尾因全套覆盖率门槛返回失败，不能记为整套构建通过。
- MinIO 官方资产完整下载、SHA256、镜像构建、HTTP health、S3 写入读取及 mc 用户/策略操作验证通过。
- 契约同步、V2-only、迁移连续性及回滚对应、schema catalog、设置消费方、台账完整性、工作流 YAML 解析、git diff --check 通过。
- 第二批真实集成：38 项，0 failures / 0 errors / 0 skipped，BUILD SUCCESS（本地选择性运行跳过全套覆盖率检查）。其中论坛图片 20 项、发帖权限矩阵 1 项、二手披露 1 项、认证材料事务 7 项、S3 存储 3 项，以及当时编译的交接类 6 项。
- 最终版本交接类按 UTC 单独重跑：7 项，0 failures / 0 errors / 0 skipped，BUILD SUCCESS；包含新增确定性串行用例、CAS 落败处理、按交接 ID 读确认终态，以及 AfterAll 的 Hikari shutdown 输出。最终文件 SHA256：`5470512b868bbe997946601c3003953370d39e9b90404cdc9336185a15ec5ba8`。
- 以上覆盖本次 10 个失败测试类最终版本的 57 项测试（17 + 32 个 MinIO 用例 + 7 个最终交接用例 + 1 个 UTC 验证码用例），没有失败、错误或跳过；不代表完整 800+ 项 CI 已通过。
- 本轮没有改动生产业务逻辑、OpenAPI、数据库迁移或 staging/production 部署。选择性测试仅在本地使用覆盖率跳过参数，CI 仍运行完整 integration profile、原覆盖率门槛及零跳过门禁。
- GitHub 新提交的完整 CI、真实 staging、支付/通知回调、真机与目标生产环境：本记录当前未验证。

原始日志保留在本机 `C:/Users/Admin/Desktop/feige-campus-recovery-20261208/github-ci/`，包括 `local-targeted-20261209.log`、`local-minio-handoff-20261209.log`、`recovery-captcha-utc-original-20261209.log`、`recovery-captcha-timestamp-diagnostic-utc-20261209.log`、`recovery-captcha-utc-fixed-20261209.log`、新增用例查错终态的 RED `local-handoff-final-20261209.log` 与最终 GREEN `local-handoff-final-fixed-20261209.log`。
