# W7 管理端 V2 页面 —— 真进程冒烟证据（2026-09-20/21）

这批文件是 `docs/architecture-v2/HANDOFF-2026-09-19.md` §29 的原始观测表。
每一行是一次对**活着的 V2 进程**发出的真实 HTTP 请求：`step / method / path / status / code / 响应体字段名 / 备注`。

## 跑法（两个快照各一轮，逐字重复）

```bash
# 1) 隔离工作树（不碰主工作树里其它工程师的 in-flight 改动）
git worktree add /c/Users/Admin/feige-v2-w7-smoke   8623d5e7   # §26 落地时的快照
git worktree add /c/Users/Admin/feige-v2-w7-smoke-b 9bff1c74   # 分支 HEAD

# 2) 打包 + 独立空库（Flyway 从 0 装起）
cd <worktree>/server-v2 && mvn -o -B -ntp -T 1C package -Dmaven.test.skip=true -Dspotbugs.skip=true
docker exec -i -e MYSQL_PWD=$PW feige-v2-dev-mysql mysql -uroot \
  -e "create database if not exists feige_campus_v2_w7b character set utf8mb4 collate utf8mb4_0900_ai_ci"

# 3) 起进程（dev container 的 mysql 映射在 3307；8192/8193 分别是两个快照）
SPRING_DATASOURCE_URL='jdbc:mysql://127.0.0.1:3307/feige_campus_v2_w7b?...allowPublicKeyRetrieval=true' \
SPRING_DATASOURCE_USERNAME=root SPRING_DATASOURCE_PASSWORD=$PW \
V2_SERVER_PORT=8193 V2_CACHE_ENABLED=true EVENTS_TRANSPORT=memory SPRING_PROFILE=dev \
java -jar target/feige-campus-v2.jar

# 4) 造管理员：注册 → 直接给私有库的 tenant_membership 补 SCHOOL_ADMIN（只加不改）→ 登录
node smoke.mjs register && <update tenant_membership set role='SCHOOL_ADMIN'> && node smoke.mjs login
node smoke.mjs run      # 12 条列表 + 筛选形状 + 登记表里的 503 + 审批/导出/幂等
node smoke2.mjs         # 8 个内容处置动作 + MFA 绑定与真 TOTP + v7 形状的写
node smoke3.mjs         # 审批单缺失/放款/下线/导出 subjectType/审计 DENIED 复核
node seam-probe.mjs     # （HEAD）回执是否回填 auditLogId —— 对接 §27.6 的接缝
```

## 为什么用私有库而不是现成的 `feige_campus_v2`

主库 V20/V23 半迁移且有别人的行，任何管理员动作都会污染它。两个私有库
（`feige_campus_v2_w7` / `feige_campus_v2_w7b`）都是 Flyway 从空库装起来的，
顺手得到的副产品：**V1~V23 / V1~V24 在 MySQL 8.4 上全新安装一次通过**。

## 载荷与事实

- 载荷全 ASCII（§13.5 的教训：Windows 控制台编码会把中文变成 `???` 并写进事实表）。
- 只在私有库里**新增**行（账号、成员关系、公告、内容、审计行）；没有改动/删除任何资金、身份、审计事实。
- `head-pass*.json|csv` 是当前分支 HEAD 的事实；`v23-snapshot-*` 是 §26 提交时快照的事实，
  两相对比可以看出 W1 的 §27 落了哪些（审计筛选、回执 auditLogId），
  以及哪些还没落（board/activity 列表 500、导出 subjectType、stats/overview）。
