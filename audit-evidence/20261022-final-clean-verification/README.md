# R-12 结案 + 工程清理最终验证（2026-10-22 凌晨）

执行时机：R-12 最终收尾（.vue 模板/脚本中文清零）与工程清理（过期临时文件/缓存/构建产物）之后。
验证对象：HEAD `a1c1b784`（清理提交）+ 未提交的 R-12 收尾改动（随后由 Lead 提交）。

## 1. 前端

| 检查 | 结果 | 日志 |
|---|---|---|
| `pnpm --filter @feige/i18n test`（8 项门禁） | **exit 0**：四语言 key 一致/无占位/参数 17412 键一致/注册表标签/源码键/发布消息 | `frontend-final-verify.log` |
| `pnpm --filter @feige/mini-program exec vitest run` | **99 文件 / 1454 tests 通过** | 同上 |
| `pnpm --filter @feige/mini-program exec vue-tsc --noEmit` | **exit 0** | 同上 |
| i18n 收尾门禁（i18n.spec 62 tests） | 模板段中文 **=0**；脚本去注释中文必须全部命中 **3 条登记例外**；页面 `.ts` 零债务 | 同上 |

R-12 最终数字：模板段 523→**0**、脚本代码级 903→**3**（errand-order 两条协议正则 + listing-publish 中文分类数据值）、
四语言 **1826 键**（`mini.tpl.*` 1099）、参数比对 **17412 键**；头像回退亦已迁 `mini.tpl.avatar-fallback*`。
剩余登记例外：`.config.ts` 25 个平台编译期标题、非页面 `.ts` 53 行内部报障信息；backlog 仅 en 母语审校/ja 母语翻译。

## 2. 后端（清理后无 target 冷启动）

| 检查 | 结果 | 日志 |
|---|---|---|
| `mvn -B -ntp test` | **BUILD SUCCESS**（2:07，全模块） | `mvn-unit-tests.log` |
| `mvn -B -ntp -Pci verify -DskipTests` | **BUILD SUCCESS**（1:38，12 模块；含 SpotBugs） | `mvn-ci-verify.log` |

`backend-run-meta.txt` 记录 HEAD 与两处退出码（均 0）。所有命令经 `scripts/v2/mvn-lock.ps1` 串行。

## 3. 工程清理摘要（本轮删除，均为未跟踪/忽略文件）

- 根临时日志/令牌残留：`tmp-clean.log`、`tmp-final8.log`、`tmp-pt2.log`、`.tmp-inject.txt`（含 JWT）、
  `.tmp-login.json`、`tmp/`（155.7 MB）、`.tmp-i18n-out`、`.tmp-i18n-dist-20260927-204718`、`.tmp-automator`、
  `.qoder`、`tmp-parsecheck/`（scratch Java）；
- 过期备份/旧构建日志：`backups/`（63.2 MB，含 2026-09/10 的旧构建/测试日志）；
- V1 本地残留：`docker/` 空壳目录与 `docker/monitoring/.env`；
- 构建/缓存产物：11 个 `server-v2/**/target`、`apps/admin/{coverage,playwright-report,test-results,dist}`、
  `apps/mini-program/dist*`、所有 `.mimosa`（60 个）/`.turbo`（7 个）缓存、`*.tsbuildinfo` 等；
- 本地敏感落盘：`audit-evidence/.admin-access.txt`、`.admin.json`、`.wv-access.txt`、`.wv-refresh.txt`、`.wv.json`；
- 误入库的工具/代理残留（提交 `a1c1b784` 删除）：`.superpowers/`、`.zcode/`、`tmp-parsecheck/`，并写入 `.gitignore`。

保留：依赖缓存（`node_modules/`、`.m2/`，离线构建需要）、本地 `.env*`（开发配置，占位值）、
`.husky/_`（git hooks 运行所需）、`patches/`（pnpm patch）、`packages/i18n/dist`（发布包入口，gitignore 显式例外）。
历史审计证据（`audit-evidence/` 已跟踪文件）按 `V2-EVIDENCE-POLICY` 保留（旧证据标记 SUPERSEDED，不删除）。

## 4. 边界

- 本目录日志中的 Maven/前端输出生成于本机（Windows + 本机 Docker 未参与本轮）；不是 staging/生产证据。
- 清理后未在无 `node_modules/.m2` 的干净 clone 上复跑；保留依赖缓存是离线可重复构建的前提。
