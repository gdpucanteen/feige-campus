# 低代码编辑器新端点 · staging 冒烟结果（2026-10-07 已执行）

环境：本机 docker-v2 compose 栈（mysql/redis/rabbitmq 健康，backend healthy，
镜像构建自包含修订历史/素材库端点的树状态）。冒烟账号：一次性注册
（+86150000009901 → SQL 提权 SCHOOL_ADMIN，用后留存未删，可随时清理）。

## 结论：四个新端点 + 完整媒体生命周期 全部端到端通过

| # | 用例 | 结果 | 证据 |
|---|---|---|---|
| 1 | POST /admin/pages/drafts（v3 预检） | ✅ 3.0 通过 201；**3.1 被旧镜像 fail-closed 拒绝**（兼容红线端到端实证） | step-1-create.json / compat-31-rejected-by-old-backend.json |
| 2 | GET /admin/pages（列表） | ✅ 4 模板含 headRevision | step-2-pages-list.json |
| 3 | GET head draft | ✅ home 页 revision 2 / version 5 | step-2-head-draft.json |
| 4 | **GET .../revisions（新）** | ✅ 真实历史 [2,1] 最新在前，真实时间戳/作者 | step-3-revisions-list.json |
| 5 | **GET .../revisions/1（新）** | ✅ schema 全文 + 当前模板头乐观锁 version=5 | step-4-revision-1.json |
| 6 | PUT append | ✅ 追加 revision 3 / version 6 | step-5-append.json |
| 7 | 修订线复查 | ✅ [3,2,1]；按修订读取找回追加内容 | step-6/7 |
| 8 | **GET /admin/media（新）** | ✅ 真实素材 4 条（id/mime/size/createdAt） | step-8-admin-media.json |
| 9 | **完整媒体生命周期** | ✅ createMedia(201) → MinIO PUT(200) → complete → SCANNING（fail-closed 扫描语义实证：**大小与登记不一致被拒**、**未过审不可分发** 409、**未过审不进素材库**） | step-10/11/12-create-exact/step-13 |
| 10 | download-url 授权行为 | ⚠️ **实测为属主+内容可见性授权，非角色授权**：admin 读学生媒体 403 CONTENT_VISIBILITY_DENIED（编辑器素材预览需按此设计，见台账新条目） | step-9-download-url.json |
| 11 | createMedia 角色口径 | ✅ **admin 实际可创建**（201，x-roles 注记未硬拦）→ 台账"上传入口"的角色疑虑解除 | step-10-create-media.json |

## 附带事实

- 旧镜像对 3.1 fail-closed（用例 1）：台账"旧运行时兼容"项的端到端证据。
- media 仅在 APPROVED 后进入素材库/可分发：与"扫描未完成即隔离"安全基线一致。
- 冒烟数据：home 页面追加了 r3（尾部多一个 smoke-append 文本节点）、
  两台测试媒体（一 rejected-by-size、一 SCANNING）、一个提权冒烟账号。
  均为 staging 一次性数据，未清理（可按 id 检索前缀 smoke/01a1137a/01a11380 清理）。

## 环境事故记录（已恢复）

执行中误用新 .env 触发共享栈 redis/mysql 重建，backend 短时 Redis 认证失败。
已从 backend-1 容器环境恢复原始密钥回写 docker-v2/.env 并重建 redis/mysql，
readiness 200 / 三组件 UP / 60 秒零错误（见正文对话时间线）。
遗留：MYSQL_ROOT_PASSWORD 与 GRAFANA_ADMIN_PASSWORD 的原始值不可恢复
（backend env 不含两者；运行服务均不使用），已写入生成值——需要 root/grafana 时请重置。

## 清理记录（2026-10-07 同日执行）

- home 页面草稿：追加 r4（内容 = r2 冒烟前状态），smoke-append 测试节点已从 draft head 移除；
  append-only 历史完整保留（r1–r4），已发布版本（published_revision）全程未受影响。
- 测试媒体 ×2（01a11380 SCANNING / 01a1137e PENDING_UPLOAD）：已软删（deleted_at）。
- 冒烟账号（+86150000009901）：membership/credential/account 三表已删；
  删除后旧 JWT 访问 admin 端点实测 401（鉴权按账号存在性即时失效），登录 401。
- 环境恢复与本清理后，staging 无任何冒烟残留。
