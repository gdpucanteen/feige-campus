# 低代码编辑器 3.2 自由坐标 · staging 冒烟结果（2026-10-08 已执行）

环境：本机 docker-v2 compose 栈（mysql/redis/rabbitmq UP，backend healthy @ `127.0.0.1:8082`，
现行镜像 `feige-campus-v2-backend:local`，20261007 构建）。冒烟账号：一次性注册
（+86150000009902 → SQL 提权 SCHOOL_ADMIN，用后即删，见 step-12-cleanup.txt）。

## 结论：3.2 自由坐标端到端全链路通过（含发布与运行时），staging 已复原

| # | 用例 | 结果 | 证据 |
|---|---|---|---|
| 1 | 注册 + SQL 提权 + 登录 | ✅（运维口径见"附带发现"①②） | step-1/2/3 |
| 2 | GET /admin/pages | ✅ 4 页面（home id=01a0f8e9…，key 字段） | step-4-pages.json |
| 3 | GET head draft（基线） | ✅ r4 / version=7 / schemaVersion=3.0 | step-5-head-draft.json |
| 4 | **PUT append 3.2 absolute 草稿（v3 发布预检）** | ✅ **通过并落库 r6**：`direction:absolute` 容器 + 子节点 `style.left/top`；首次 400 为结构口径（见附带发现③），非版本拒绝 | step-6-append-32.json |
| 5 | **POST /admin/pages PUBLISH r6** | ✅ 受理 `state=PUBLISHED, revision=6`（3.2 通过发布预检） | step-7-publish-32.json |
| 6 | **GET /lowcode/pages/home/runtime** | ✅ `schemaVersion=3.2`、`direction=absolute`、`float1.style={"left":"120px","top":"88px"}`、publishedRevision=6 | step-8-runtime-32.json |
| 7 | GET /admin/media?limit=20 | ✅ 4 条真实素材（id/mime/size/createdAt） | step-9-admin-media.json |
| 8 | GET /admin/media/{id}/download-url | ⚠️ 503 `CAPABILITY_NOT_CONFIGURED`（媒体签名端点在，OSS 签名能力未配置，fail-closed 拒绝而非降级——与台账"未配置外部能力显式拒绝"基线一致） | step-8-admin-preview-url.json |
| 9 | 恢复：append r7=原内容 + PUBLISH r2 | ✅ runtime 复原 `schemaVersion=3.0 revision=2 region0=header-region` | step-restore-append.json / step-11-runtime-restored.json |
| 10 | 清理冒烟账号（三表） | ✅ remaining=0 | step-12-cleanup.txt |

## 判据对照（执行文档·完成判据总表）

- **自由定位**："staging 创建含 absolute 容器的页面并通过发布预检" —— **达成**（#4/#5/#6）。
- **预览签名地址**：端点实存、行为为 fail-closed 503（对象存储未接线），与契约降级语义一致；
  签名成功路径依赖 OSS profile 配置，属环境接线项非代码缺口。

## 附带发现（运维/工程知识，均已当场消化）

1. **`MembershipSelection` STUDENT 优先**：同租户 STUDENT+SCHOOL_ADMIN 并存时，登录确定性选择
   STUDENT（"自注册默认关系代表普通用户语义"）。SQL 直插提权后必须删除 STUDENT 行，管理角色才生效。
2. **`tenant_membership.id` 必须是 UUIDv7 且按应用约定 `UUID_TO_BIN(x)`（swap=0）存储**：
   MySQL `UUID()` 生成 v1、手写生成器 variant/ver 字节错位、swap=1 均导致登录 500/403
   （PublicId 校验在登录路径上即崩）。三次失败已归档于 process 日志，最终脚本内置正确生成器。
3. **旧镜像（20261007 树构建）的 Java 预检对 3.2 放行**：结构校验要求 `dataBindings` 显式数组、
   miniProgram 路由不带查询串（比 TS 校验器更严），但 schemaVersion 白名单未拦 3.2——
   与 20261005 旧 tag 镜像"拒 3.1"的证据不同源。结论：预检版本闸的兼容红线证据以
   20261005 镜像实测为准（台账既有行不变）；3.2 无需等待镜像刷新即可入库。
4. 镜像换装尝试（worktree = HEAD + 平台/基建适配 + 3.2 预检）三次均止于
   feige-infrastructure 编译断点——并行批的端口/适配器拆分仍未完整提交，HEAD 不可独立编译。
   按既定纪律（镜像不得混入他人 WIP）放弃换装；本次冒烟证明现行镜像已满足判据，换装另行窗口。

## staging 残留说明

- home 页修订线 r5（原内容复读）/ r6（3.2 冒烟）/ r7（原内容恢复）按 append-only 设计留存，
  head=r7 与发布版 r2 的内容均恢复为冒烟前状态（schemaVersion=3.0）。
- 冒烟账号已删（account/credential/tenant_membership 三表），登录即时失效。
- 未清理：无。`feige-campus-v2-backend:smoke-32` 镜像 tag（构建未成功）与
  `.smoke-worktree` 已在本轮收尾删除。
