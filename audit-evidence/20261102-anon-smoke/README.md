# 匿名功能 staging 端到端冒烟证据（2026-11-02）

- 提交基线：`a52c41af`（镜像 `smoke-a52c41af`，image id `a281e6b1d3e13a15805890e…`）与 `5d498974`（镜像 `smoke-g6fix`，image id `f245c6b923bdd3497…`，G6 修复后重建）
- 环境：本机 Docker Desktop 29.8.0 + `docker-v2` compose 中间件（mysql/redis/rabbitmq，V138/V139 由后端启动时 Flyway 实装）；后端为独立容器挂 `feige-v2-net`，`SERVER_PORT=8092`，`EVENTS_TRANSPORT=rabbit`，`ANON_PERSONA_SECRET` 经 `--env-file docker-v2/.env` 注入
- 口径说明：注册/登录/发帖/评论/管理操作全部走真实 REST API（`X-Client-Version: 2.0.0`）；**禁言一步为 DB 直置 `muted_until` + API 验闸**（管理端禁言 API 需 MFA otp，冒烟 TOTP oracle 未走通，见「遗留」）；机审未配微信凭据按设计降级 `PENDING_REVIEW`，过审走管理端 APPROVE
- 交互转录：本会话 Bash 命令与响应（2026-11-02 03:40–04:30 时段）；本文件为归档摘要

## 结果总表

| # | 冒烟项 | 结果 | 关键证据（响应摘录） |
|---|---|---|---|
| S1 | 后端容器 + Flyway V138/V139 真库实装 | ✅ | 日志 `Migrating schema … to version "138 - anonymous persona"` / `"139 - notification actor alias"` |
| S3 | 注册+登录（captcha 关闭口径） | ✅ | 三账号 201/200 |
| S5 | 匿名发帖 persona 下发 | ✅ | `author:{authorId:5683…(别名), anonymousName:"攒硬币的米娅", anonymousAvatar:"fox", anonymous:true}`；状态按预期 `PENDING_REVIEW` |
| S6 | ownedByViewer 本人/他人视角 | ✅ | 本人 `true`；他人键缺席 |
| S7→G6 | 跨帖防关联 | 先**红后绿** | 首测：两帖昵称互异但 authorId 相同（5683…）→ **真 bug**；修复 `5d498974` 后复测：P5 `458f8ef4…清晨的路灯` vs P6 `00100c54…写日记的木马`，别名+昵称双互异 ✅ |
| S8 | 匿名评论三定律 | ✅ | 楼主自评复用帖主 persona（攒硬币的米娅/fox）；B 两条评论同一身份（戴墨镜的里奥/frog）；线程内 distinct 身份恰 2 个 |
| S9 | 通知昵称（V139） | ✅ | `notification.actor_alias` 非空 1 行 |
| S10 | 揭示 + 审计 | ✅ | `author-identity` 返回真实 authorId（01a198b2-07f9-7000-af20…=A 真实 UUID）+ displayName + auditLogId；`operation_audit` `CONTENT_AUTHOR_REVEAL` 1 行 |
| S11 | 禁言 → 匿名写路径拦截 | ✅（口径见上） | 匿名发帖与匿名评论均 `403 ACCOUNT_MUTED(20016)`「您已被禁言，剩余时间…」；解禁后恢复 |
| S12 | 租户开关 | ✅ | PUT `content.anonymousPostingEnabled=0` 后匿名评论 `409 CONFLICT「匿名发布当前关闭…」`，实名评论不受影响；还原=1 |
| S13 | 环境还原 | ✅ | 开关回 1；账号解禁；后端容器已移除 |

## 冒烟发现并已修复

1. **G6 跨帖防关联未闭合（真 bug，已修）**：`ContentApplicationService.snapshotFor` 仍用 2 参 `pseudonymFor`，帖子行 `author_pseudonym_id` 全局恒定；修复为 `pseudonymForScope(…, contentId)`（提交 `5d498974`，content 模块回归 177/177 绿 + 镜像重建复测通过）。
2. 冒烟侧注意事项（非产品缺陷）：镜像 `SERVER_PORT=8082`（Dockerfile ENV）覆盖 `V2_SERVER_PORT`；login/publish 幂等键与 `X-Client-Version` 头为必带；Git Bash 对 `--data-raw` 中文易乱码（ASCII 体规避）。

## 遗留（如实登记）

1. **管理端禁言/拉黑 API 的 MFA otp 冒烟 oracle 未走通**：TOTP 实现经 RFC 6238 向量自检正确，多次 `AUTH_MFA_INVALID` 未定位（疑似绑定票据与 otp 校验链路的测试架问题），且多次失败触发管理员登录锁定预算。**「揭示→MFA+审计→禁言」全 API 链的人肉验收仍需持真实验证器的操作员执行**（发布清单人工项）。
2. 本机 compose 为单副本 dev 拓扑；多副本/真实微信回调/对象存储/ES 未在本轮验证面内。
3. 冒烟期间两会话并发操作 git 索引产生一次提交竞态（`5d498974` 内混入并行台账文件内容，无内容损失，归属已在提交说明外注明）。
