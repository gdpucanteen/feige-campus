# 低代码三页性能实测（staging · 真实测量口径）

- **日期**：2026-10-03
- **环境**：staging compose 栈（fix4 双副本 + nginx TLS + MinIO），8085 快照查看器（同源反代）
- **方法**：网络层 curl 硬测量（含/不含 gzip）+ 浏览器 Performance API（登录态，渲染校验发生）
- **口径声明**：这是**真实测量**，不是 Lighthouse 评分、不是真机数据——runbook §8.4 性能行按「部分证据」登记；FCP/LCP 在 ZCode 内嵌浏览器不报告（查看器遥测限制），留待标准环境补测。

## 网络层（curl，经 nginx → :443 闸门 → backend）

| 目标 | TTFB | 总时延 | 体积 |
|---|---|---|---|
| index.html（:8085） | 2.5ms | 2.7ms | 1.4KB |
| js/app.js | 2.0ms | 4.1ms | 466KB raw / **170KB gzip** |
| js/819.js | 2.2ms | 3.8ms | 372KB raw / **111KB gzip** |
| GET /lowcode/pages/home/runtime（登录态，全闸门链） | 76ms | 76ms | 4.9KB |
| GET /activities（gzip） | — | 27ms | 577B |
| GET /lowcode/pages/product-detail/runtime（gzip） | — | 21ms | 1.5KB |

**JS 总载荷 ≈281KB gzip**（Taro 4.3 H5 主包两个块，nginx gzip 开启）。

## 浏览器侧（登录态，每页渲染校验通过）

| 页面 | DCL | load | API 调用 | 渲染校验 |
|---|---|---|---|---|
| /#/home | 104ms | 108ms | 4 | ✅ 飞鸽校园标题在 |
| /#/activity（带 activityId） | 76ms | 81ms | 4 | ✅ 活动介绍在 |
| /#/product（带 listingId） | 71ms | 75ms | 3 | ✅ 立即购买在 |

> FCP/LCP：内嵌浏览器 paint timing 恒为空（查看器限制），无数据；首次访问（冷缓存）的 Lighthouse 分与真机数据均未测。

## 期间运维事件（防复发）

1. Docker Desktop 停机导致全栈离线；重启引擎后 `docker compose up -d`（无 IMAGE_TAG 覆盖）
   第二次把 backend 顶回 `:local` 旧镜像 → runtime 404 复现 → 发现后恢复 fix4，
   **`.env` 的 IMAGE_TAG 已钉到 staging-20261003-fix4**（文件不入 Git），杜绝再发。
2. alertbridge unhealthy 为 compose 注释声明的**设计行为**（未配真实 webhook 禁止静默丢告警）；
   它卡依赖链时直接 `docker start backend-*` 绕过，不影响业务链路。

## 结论

服务端与网络层各环节（TTFB 2-76ms、JS gzip 281KB、API 21-27ms）无性能红旗；
首屏时延数字来自缓存友好的查看器环境，**不能**外推为弱网/冷启动/真机结论。
