# 低码页面"发布后立即生效" · 实测与代码审计（2026-10-08）

环境：本地 docker 栈 `feige-v2-backend-2`（healthy，8082）、mysql/redis/rabbitmq UP。
对象页面：home（id 01a0f8e9-…）。冒烟账号：一次性注册 +86150000009904（提权 SCHOOL_ADMIN，用后即删）。

## 结论：发布后立即生效，端到端成立（服务端无缓存、客户端换版判据可靠）

| # | 步骤 | 结果 | 证据 |
|---|---|---|---|
| 1 | 读 head 草稿（基线） | ✅ r8 / version=14 / schemaVersion=3.0 | step-1-head.json |
| 2 | append 标记修订（尾部加 effect-probe 文本节点） | ✅ r9 落库 | step-2-append.json |
| 3 | POST PUBLISH targetVersion=9 | ✅ 受理 `state=PUBLISHED, revision=9` | step-3-publish.json |
| 4 | **同秒级 GET runtime** | ✅ `revision=9`、releaseId 已轮换、schema **含 effect-probe** | step-4-runtime-immediate.json |
| 5 | 恢复：append r10=基线内容 + PUBLISH r8 | ✅ runtime 复原 `revision=8`、无标记 | step-5/6/7 |
| 6 | 清理冒烟账号（三表） | ✅ remaining=0 | step-8-cleanup.txt |

## 代码审计（为什么"立即生效"是结构保证，不是巧合）

1. **服务端 runtime 读取无缓存**：`V2LowcodeRuntimeController` → `PagePublisher.publishedRuntimePage`
   直查库（template → publishedRelease → revision 三步），不经过任何 Redis/本地缓存——发布事务落库后，
   下一次 GET 即返回新 releaseId/schema。
2. **客户端换版判据可靠**：mini 端 `useDidShow` 每次页面显示都 `page.refresh()` 重新拉取；
   `runtime-page-store` 以 **releaseId**（不可变发布单 ID）为换版键——新发布必然新 releaseId，
   `verified` 缓存随即换新。已在页面内的用户切回（didShow）亦触发刷新。
3. **编辑器预览**：画布 iframe 走实时广播通道（BroadcastChannel/postMessage），编辑态所见即所得，
   与发布链路正交。

## 恢复与残留说明

- 线上：home 已恢复为冒烟前内容（r8，schemaVersion=3.0，无标记节点，runtime 实测断言）。
- head 草稿线：r9（冒烟内容）/ r10（基线内容恢复）按 append-only 设计留存，head 语义 = 基线内容。
- 冒烟账号已删（三表，登录即时失效）。
