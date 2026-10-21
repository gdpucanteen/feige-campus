# 生产依赖安全审计修复（2026-10-22）

## 发现（来自并行会话的上线前审查）

`pnpm audit --prod` 基线：**18 个漏洞（2 critical / 8 high / 7 moderate / 1 low）**，且 CI 无前端依赖审计步骤。
证据：`audit-evidence/20261022-pre-launch-audit/pnpm-audit-20261022.{txt,json}`（平行会话产物，未提交）。

## 修复

根 `package.json` 的 `pnpm.overrides` 追加/收紧（全部为有官方 patched 版本的项）：

| 包 | override | 修复前 |
|---|---|---|
| `proxy-addr` | `>=2.0.8` | critical（IPv4-mapped IPv6 IP 伪造） |
| `shell-quote` | `>=1.11.0` | critical（命令注入） |
| `compression` | `>=1.8.2` | high（内存泄漏 DoS） |
| `follow-redirects` | `>=1.16.1` | high ×2（凭据头跨域剥离/正则转义） |
| `launch-editor` | `>=2.14.2` | high/moderate（Windows 路径/命令执行） |
| `source-map-js` | `>=1.2.2` | high（source map DoS） |
| `vite` | `>=8.3.3` | high/moderate/low（launch-editor/文件读取/跨域） |
| `@vue/server-renderer` | `>=3.5.42` | high（XSS） |
| `joi` | `>=18.2.9` | moderate（`__proto__` 原型替换） |

`pnpm install --no-frozen-lockfile` 后 lockfile 同步（store 覆盖版本均可获取）。

## 结果

| 检查 | 修复前 | 修复后 |
|---|---|---|
| `pnpm audit --prod` | 18（2 critical/8 high/7 moderate/1 low） | **1（1 high）** |
| `pnpm audit --prod --audit-level=critical` | exit 1 | **exit 0** |
| 已知残留 | — | `braces` `<=3.0.3`，**GHSA-vfj7-8cjw-p6xm / CVE-2026-93687**，截至 2026-10-22 **无 patched 版本**（属构建/开发链），`--audit-level=high` 仍 exit 1 |

**CI 增补**：`.github/workflows/ci-v2.yml` v2-frontend 加一步
`pnpm audit --prod --audit-level=critical`（critical 必须为 0；braces high 无修复版本，按上方 advisory 登记并在证据台账跟踪，不静默忽略）。

## 回归验证（依赖覆盖后）

| 检查 | 结果 | 日志 |
|---|---|---|
| `pnpm --filter @feige/mini-program exec vitest run` | 103 files / 1477 tests 通过 | `mini-vitest.log` |
| `pnpm build:admin` | exit 0（vite build 成功） | `admin-build.log` |
| `pnpm --filter @feige/mini-program build:weapp` | exit 0（Taro 编译成功；仍有 webpack 体积建议 warning） | `mini-weapp-build.log` |
| `pnpm --filter @feige/i18n test` | 8 项门禁全绿 | `i18n-test.log` |
| `node scripts/check-frontend-bugs.mjs` | 0 errors / 0 hints | `frontend-bugs.log` |

## 边界

- 未在 GitHub Actions 真实 runner 跑新增 audit 步骤；本地 `pnpm audit` 与 CI 同命令。
- `pnpm audit` 依赖 npm registry 实时数据；CI 网络失败会显式红，不用缓存旧结果冒充通过。
- braces 为**已知无修复版本**的 high（构建链），不是本次修复遗漏；若上游发布 patched 版本，需补 override 并删除该登记。
- 未升级 Taro 自身的 major；overrides 只做受控点修复，避免 Taro 运行时大版本漂移。
