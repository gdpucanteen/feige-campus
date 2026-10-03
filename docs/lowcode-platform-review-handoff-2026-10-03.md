# 低代码平台首期交付 · 审查交接材料（runbook §12 索引）

- **日期**：2026-10-03
- **分支**：`codex/lowcode-platform-foundation`（基线 `665cd0b0` 起 72 个提交，其中低代码/H5/staging 轨道约 39 个，其余为并行轨道：论坛/观测栈/二手/跑腿）
- **口径声明**：本文是审查入口**索引**，逐项指向 `audit-evidence/` 与 `docs/` 中的原始证据；证据文件以各自时点为准。多会话并行开发同一工作树，浏览器级验证的结论边界见 §5。

## 1. 交付轨道与关键提交

| 阶段 | 代表提交 |
|---|---|
| Schema v3 / 组件 / 数据源 / 路由注册表 | 首期四阶段（`audit-evidence/lowcode-phase1..4-*-gates-*.txt`） |
| 发布/回滚/审计 + 真实 MySQL 演练 | `256400c6` |
| H5 白屏根因修复（SFC 根组件→官方 options 形态） | `543b566c` |
| hash 路由 + 手机壳版式 | `e63cad27` / `fcdf87b8` |
| slug 一致性闸门（部署实测缺陷） | `463e30e1` |
| nginx API 反代断链修复（:80→:443） | `f7d1c933` |
| H5 全局返回栏 | `5c94750b` |
| activities 详情端点（数据源背书）+ sync 门禁增强 | `6b67754c` |

## 2. 证据索引（均在 `audit-evidence/`）

- **基线与门禁**：`lowcode-baseline-*.txt`、`lowcode-phase1~6-*-gates-*.txt`（每阶段门禁输出）
- **真实环境演练**：`lowcode-real-env-verification-20260930.txt`（发布→换版→回滚真实 MySQL 全链 + **2026-10-02 证据修正附记**：跨版本对照实验作废声明，必读）
- **staging 部署全记录**：`staging-deploy-20261002.txt`（镜像/滚动替换/种子/fail-closed 两态/Jackson3 移交，多次追加）+ 三个镜像构建日志
- **K8s 清单门禁**：`k8s-verify-deploy-staging-20261002.log`（PASS 60/60）+ `k8s-staging-render-20261002.yaml`
- **H5 渲染截图**：`lowcode-h5-verification/`（390px/1440px 终态）、`lowcode-h5-8085-rendered/campus-home/chrome-bar/datalist-live/activity-detail-*.png`
- **批次 A 启动清单**：`docs/lowcode-platform-batch-a-migration-2026-10-02.md`

## 3. 契约与测试状态

- 契约测试 **113/113**（含路由表 183 操作计数、生成物逐行同步、负对照）
- 服务端：`V2CampusControllerTest` 15/15、`V2AdminOperationControllerTest` 35/35、平台预检 7/7、runtime 控制器 4/4
- 门禁：`check-contract-sync` 通过（含本轮新增 `DATASOURCE_PATH_UNCONTRACTED` 数据源背书断言）
- OpenAPI diff：activities 详情端点等（注意 `6b67754c` 按整文件提交带入并行会话的契约改动，已在提交信息披露）

## 4. 三页验证矩阵的实际状态（诚实口径）

| 项 | H5 | 小程序 | 说明 |
|---|---|---|---|
| 首页（home） | ✅ 浏览器实测（完整模板+真实数据+返回栏） | ⚠️ weapp 可构建，**未真机验证** | 截图见证据索引 |
| 活动详情（activity-detail） | ✅ 渲染/倒计时/登录闸门/fail-closed 两态 | ⚠️ 同上 | `ds-activity-detail` 后端端点已补（`6b67754c`），浏览器复验待 staging 恢复 |
| 商品详情（product-detail） | ✅ 浏览器实测（真实商品绑定+购买入口+推荐列表） | ⚠️ 同上 | 2026-10-03 补齐：OSS/MinIO 启用 → 真实认证流（提交→凭证 MinIO 直传→MFA 管理审核）→ 商品上架 → 页面发布。购买走注册原生动作 `trade:secondhand:order-create`，装修页不伪造交易。阻塞链全部解开（详见 `staging-deploy-20261002.txt` 10-03 追加段）；图集空态正常（商品无媒体） |
| 发布→换版→回滚 | ✅ 真实 MySQL 演练 + staging 两次实战 | 同左（服务端行为） | 证据见 §2 |
| 恶意配置拦截 | ✅ 服务端预检（契约测试 22 例） | 同左 | 发布门禁 |
| 性能/弱网/缓存 | ⚠️ 部分证据（真实测量） | ❌ **未测** | 网络层 curl+浏览器时序实测（JS gzip 281KB、API 21-76ms、三页渲染 DCL 71-108ms），见 `lowcode-perf-real-measure-20261003.md`；Lighthouse 分/冷缓存/弱网/真机未测 |

## 5. 未验证项与已知缺陷（审查者重点关注）

1. **小程序真机**：weapp 构建绿，但真机渲染/交互无验证（无设备）。
2. **staging API 当前不可用**：并行会话 Spring Boot 3.5→4.1 迁移在途（Jackson 3 配置绑定），其提交 `44530b4e` 已登记根因与修复计划；数据库迁移状态已与工作树一致（V48-50 按序重放），任何含其修复的镜像可直接启动。详情端点浏览器复验待此恢复。
3. **并行会话组件批次**（data-list/countdown 等的组件实现）未合入主干；合入后需**干净树**重建双端产物复验 H5（多会话并行期的浏览器结论已作废一次，见证据修正附记）。
4. **ds-activity-detail 已补端点**但浏览器端复验待恢复（同 2）。
5. **CSP connect-src 疑难**（IAB Chromium 下同源拦截异常）：待标准 Chrome 复现判定，源码 CSP 未动。
6. **批次 A**（campus/notifications/user-profile/search）：启动清单已交，实现排在组件批次合入与 ZoneHost 契约定稿之后。
7. **备份/恢复、告警送达、多副本 HA**：本轮未触发，维持未验证登记。
8. **安全扫描**：Mimosa 对存量/并行测试文件报 23 项 high（硬编码凭据/弱加密提示），归属相应文件所有者，本轨道未改这些文件。
9. **staging OSS/Media 已配置**（2026-10-03）：MinIO（storage profile）+ `feige-v2-media` 桶 + OSS_* env（值在 gitignored 的 docker-v2/.env，不入 Git）。认证材料上传/审核全流程走通；此前 503 拒收为能力门禁正确行为。
10. **首期三页验证（H5 端）全部完成**（2026-10-03）：home / activity-detail / product-detail 三页均以真实数据浏览器实测（发布→换版→绑定→渲染→动作），矩阵见上表；小程序端仍待真机。

## 6. 审查建议动线

1. 先读 `lowcode-real-env-verification-20260930.txt` 的**证据修正附记**（了解哪些早期结论作废、为什么）；
2. 按 §2 索引核对各项证据与提交；
3. 用 §4 的诚实口径对照 runbook §13 完成定义——**首期技术验证在 H5 端成立，小程序端与性能/弱网面明确未完成**，不应按"全部完成"验收。
