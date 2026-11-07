# 2026-11-07 staging 恢复演练 + 应用烟测证据

执行环境：本机 Docker Desktop 29.8.0，`docker-v2` compose staging 拓扑（backend/mysql/redis/rabbitmq 全 healthy）。

## 1. 恢复演练（scripts/v2/recovery-drill.mjs，全量 D1–D4）

退出码 0，全部断言通过（详细输出见同目录 `recovery-drill-*.log` / manifest）：

- D1 MySQL 全量备份 → 空实例恢复 ✅
- D2 PITR 到误删前一刻 + 反证（重放已应用事务致命）✅
- D3 Redis AOF 跨重启存活、dump.rdb 不存在 ✅
- D4 RabbitMQ definitions.json 重建拓扑（21 队列/绑定三元组逐项相等）+ quorum 消息跨重启 ✅
  - 新卷重建节点：拓扑回来、应用账号需人工补（手册既有口径）✅

## 2. 真备份（compose staging MySQL）

```
产物 365586 字节 / 181 张表（CREATE TABLE 对账通过）
sha256 ae4e9a52…d04b7cd8e
GTID 锚点 d8c0302b-b552-11f1-b83e-9e7b39dcccd4:1-6982
未上传跨故障域（OBJECT_STORAGE_URI 未配）→ 脚本按 fail-closed 不计"可用备份"（如实）
```

## 3. 恢复脚本护栏自检（restore-drill.ps1 -SelfTest）

8/8 PASS（注入第二个库名必红、正常路径必绿）。

## 4. 部署前校验（verify-deploy.ps1）

62 PASS / 1 INFO —— 清单层门禁通过。

## 5. 应用烟测（backend 镜像重建 → 真库启动）

发现并处理一个**真问题**：

- 现象：backend 启动 fail-closed，`Detected failed migration to version 152 (favorite folder active name unique)`。
- 根因：staging 存量有同名 ACTIVE 收藏夹重复行，V152 的函数唯一键 `uk_folder_active_name` 建键失败。
  V152 注释自登记"staging 当前无生产数据需人工去重，登记为发布检查项"——本次实测证实该检查项是**真实的**。
- 处置：按登记口径人工去重（每组同名保留最早一行，其余软删 1 行），清 failed 迁移行，重放成功。
- 结果：`Successfully applied 1 migration … now at version v152`，`Started FeigeV2Application`，
  容器 healthcheck healthy，readiness UP（db/redis/rabbit 全 UP）。

端点烟测（带 `X-Client-Version: 2.0.0`）：

| 端点 | 结果 | 判读 |
|---|---|---|
| GET /api/v2/agreements/consents-required | **200** | 公开读 + 版本闸门放行 ✅ |
| GET /api/v2/secondhand/categories | 401 TENANT_CONTEXT_MISSING | 登录态端点匿名被拒——鉴权正常 ✅ |
| GET /api/v2/forum-settings/client | 401 | 同上 ✅ |
| 无版本头任意端点 | 426 CLIENT_UPGRADE_REQUIRED | 版本闸门正常 ✅ |

## 移交项（给 V152 归属会话）

1. 生产/预发上线前必须先跑同名收藏夹去重 SQL（本文档 §5 的 UPDATE），否则 V152 会让应用 fail-closed 拒启——这正是迁移注释里登记的"发布检查项"的实测印证。
2. Flyway failed 行清理 + 重放是既有规程（V2-RECOVERY-DRILL.md），本次照章执行。

## 边界声明

- 对象存储未配置：备份"本地产物完成、跨故障域未上传"，**不构成可用备份**（脚本口径）。
- 真实微信支付回调、微信通知、VIP 真机购买未测（需外部凭据与真机），仍为发布前待办。
