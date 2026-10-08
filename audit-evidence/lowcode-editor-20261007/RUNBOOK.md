# 低代码编辑器新端点 · staging 实测 runbook（待执行）

> 生成：2026-10-07。四个新端点/能力（修订线×2、素材库、素材下载授权）单元与契约层全绿，
> 但 **staging 实测未执行**——执行当时工作树含另一并行工作者的未提交改动
> （feige-social/rabbit 测试半成品），后端镜像从工作树构建会混入他人 WIP，证据不纯。
> 本 runbook 交给树属主在干净窗口执行，预计 15 分钟。

## 1. 前提

```bash
# 1) 工作树干净（git status 无 server-v2 未提交改动）
# 2) 环境文件
cp docker-v2/.env.example docker-v2/.env
#    填齐 CHANGE_ME_*：数据库/Redis/RabbitMQ 密码、JWT_ACCESS_SECRET/JWT_REFRESH_SECRET/
#    PHONE_HMAC_SECRET（openssl rand -base64 48）、RSA_PRIVATE_KEY（base64 DER）、
#    SCHOOL_ENCRYPT_AES_KEY（32 字节）、PAYMENT_CALLBACK_* 指向本机 nginx 域
# 3) 构建后端镜像并起拓扑
cd server-v2 && mvn -B -ntp clean package -DskipTests && cd ..
docker compose -f docker-v2/docker-compose.yml --env-file docker-v2/.env up -d
docker compose -f docker-v2/docker-compose.yml --env-file docker-v2/.env ps   # 全部 healthy
```

## 2. 取运营令牌

账号引导见 `docs/operations/V2-RELEASE-CHECKLIST.md`（运营账号 bootstrap 段）。

```bash
BASE=http://localhost:8092   # 或 nginx 暴露口
TOKEN=$(curl -s -X POST "$BASE/api/v2/auth/login" -H 'Content-Type: application/json' \
  -d '{"account":"<运营账号>","password":"<密码>","deviceId":"smoke-20261007"}' | jq -r '.accessToken')
AUTH="Authorization: Bearer $TOKEN"
```

## 3. 用例与判据（逐条归档输出）

```bash
OUT=audit-evidence/lowcode-editor-20261007
mkdir -p "$OUT"
```

| # | 请求 | PASS 判据 |
|---|---|---|
| 1 | `POST $BASE/api/v2/admin/pages/drafts`（Idempotency-Key 随机；body: slug=home, name=冒烟, schema=模板 JSON，可用 `node -e "console.log(JSON.stringify(require('./packages/api-contract/src/lowcode/templates.ts')))"` 或直接取 `templates.ts` 里 campus-home-v1 快照） | 201，`revision=1` |
| 2 | `PUT .../pages/{id}/drafts`（expectedVersion=步骤1回执 version；schema 同上） | 200，`revision=2` |
| 3 | `GET .../pages/{id}/revisions` | 200，数组长度 2、`[0].revision=2`（最新在前）、无 schema 字段 |
| 4 | `GET .../pages/{id}/revisions/1` | 200，`schema` 为 r1 内容、`version` 为当前模板头锁（≠步骤1的 version，因已 append） |
| 5 | `GET /api/v2/admin/media?limit=20` | 200，`items` 数组（新库为空数组亦可）、`hasMore` 布尔 |
| 6 | `GET /api/v2/media/{真实媒体ID}/download-url`（admin token） | 记录**实际行为**：200（授权放行 → 素材预览可用）或 401/403（角色口径待开）。两种都算"证据归档"，前者同时关闭台账"实测"项 |
| 7 | `POST /api/v2/media`（admin token） | 记录实际行为：403（x-roles: STUDENT 生效）= 台账"上传入口需角色口径确认"的实证 |

每条：`curl -s -H "$AUTH" ... | tee "$OUT/step-N.json"` 并在 `RESULTS.md` 记录判据结论与时间戳。

## 4. 收尾

- 全 PASS：更新 `docs/architecture-v2/LOWCODE-EDITOR.md` 台账，去掉"staging 未实测"标注，引用本目录。
- 步骤 6/7 若为 403：按台账既有两行保留（角色口径待产品确认），其余标注实测通过。
