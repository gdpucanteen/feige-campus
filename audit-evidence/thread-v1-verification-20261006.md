# 串文 v1 前半批 staging 验收 — 2026-10-06

提交：bc84bb71（V60 + 写闸 + 链读端点）+ 串文创建侧契约补全

## staging E2E（真实 HTTP 栈，过审以 SQL 按审批动作补状态——真实审批路径由单测 world.approve 覆盖）

1. 发布串根 POST → 201，SQL 过审
2. 追加 POST 带 threadRootId=根 → 201，详情回带 threadRootId=根（归一生效）
3. 链读 GET /contents/{mid}/thread → 返回串内追加帖（mid+后续，根帖由详情自携）
4. 跨作者追加 → 403 "只能续写自己的串"
5. GIF：媒体白名单 image/* 已含 image/gif 全链路支持（上传/挂载/Taro image 原生动图），零开发

## 门禁
contract 35 / contract-sync 零登记（listContentThread 登记下半批）/ migrations V1..V60 连续

## 遗留（下半批）
- 详情页串链渲染 + "续一条"入口（读 listContentThread + 发布页带 threadRootId 路由参数）
- 接入后删除 check-contract-sync 登记行
