# 管理端话题管理（后端/契约）验收 — 2026-10-06

提交：5f2c9bd8（POST/GET /admin/topics，幂等创建 + 全量列表）

## staging 实测
- 学生账号 POST /admin/topics → 403（administrator 闸生效 ✓）

## 正向路径状态
- 创建幂等逻辑（同名 ACTIVE 返回既有 + created=false 回告）由 TopicQueryService 实现与
  端口先查后插覆盖；SCHOOL_ADMIN 正向 curl 待 staging admin 凭据（同支付渠道一并列为本环境
  未验证项——注册链路只产 STUDENT）。
- admin FE 话题管理页（列表+创建表单）下一迭代接入，登记行已入 check-contract-sync。

## 门禁
contract 35 全绿（201 操作/107 写/50 列表/66 管理端）· content 232 + infra 793 + web 735 全绿 ·
contract-sync 登记零差异（admin topics 两行排期）· migrations V1..V60 连续
