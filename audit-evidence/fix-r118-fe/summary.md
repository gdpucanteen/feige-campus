# FIX-118-FE 证据：R-118 前端依赖 overrides 落地

- 时间：2026-10-20（Asia/Shanghai）
- 基线 HEAD：ec86f014；执行者：前端子代理（pnpm 独占）
- 动作：根 `package.json` `pnpm.overrides` 补 7 键（K3-1/11 §2.2 清单）→ `pnpm install` → `pnpm audit` / `type-check` / `test` 验证

## 1. overrides 前后对比

### 前（14 键，2026-10-20 审计快照）
swiper / lodash / fast-uri / brace-expansion×4 / browserslist / nanoid / webpack / webpack-dev-server / uuid / esbuild / postcss / dompurify / qs / joi。

### 后（21 键，新增 7 键）
```json
"vm2": ">=3.11.8",
"axios": ">=1.20.0",
"lodash-es": ">=4.18.0",
"adm-zip": ">=0.6.0",
"serialize-javascript": ">=7.0.3",
"svgo": ">=3.3.5",
"http-cache-semantics": ">=4.1.1"
```

### lock 实测落地版本（node_modules/.pnpm 目录名核对）
| 包 | override 前 | override 后 | audit advisory 簇变化 |
|----|------------|------------|----------------------|
| axios | 1.18.1 | **1.20.0** | 12 条 high → **0** |
| vm2 | 旧版 | **3.12.2** | 45 条 critical → **0** |
| lodash-es | 旧版 | **4.18.1** | 3 条 high → **0** |
| adm-zip | 旧版 | **0.6.1** | 8 条 high → **0** |
| serialize-javascript | 旧版 | **7.1.2** | 2 条 high → **0** |
| svgo | 旧版 | **4.1.0** | 2 条 high → **0** |
| http-cache-semantics | 4.2.0 | 4.2.0（>=4.1.1 范围内） | 1 条 high → **仍报**（advisory 标注 Patched <0.0.0，无修复版，override 无法解除） |

## 2. pnpm audit 前后对比（--registry=https://registry.npmjs.org）

| 指标 | 前（R-32/11 §2.1） | 后（本次实测） | 变化 |
|------|------------------|--------------|------|
| 总数 | 87 | **24** | -63（-72%） |
| critical | 26 | **5** | -21 |
| high | 33 | **9** | -24 |
| moderate | 28 | **10** | -18 |

残留 24 条（全部 dev/构建链，运行时 bundle 仍零直接命中）：
- 无修复版（Patched <0.0.0）：decompress×3（zip slip，@tarojs/cli > download-git-repo）、git-clone、html-minifier、braces、http-cache-semantics
- 可修但未在本批：seroval×2（solid-js@1.9.14，>=1.6.3）、proxy-addr（>=2.0.8）、shell-quote（>=1.11.0）、compression（>=1.8.2）、source-map-js（>=1.2.2）、@vue/server-renderer（>=3.5.42）、glob（>=10.5.0）、got（>=11.8.5）、decode-uri-component（>=0.5.0）、colord（>=2.9.4）、joi@18.2.8（>=18.2.9 未发布）、postcss-selector-parser（>=7.1.6）
- 注：部分残留项（seroval/proxy-addr/shell-quote 等）在原 87 条基线外新出现——advisory 库随时间更新，非 override 引入的回归。

## 3. 回归验证

- `pnpm install`：退出 0；下载 11 包（override 目标升级）；peer 警告为存量（pinia/react/vite 版本错位，与本批无关）。
- `pnpm type-check`：退出 0；turbo 9/9 任务成功（含 admin vite build 2667 modules 2.47s + mini weapp taro build 23.84s 全量构建链）。日志：typecheck.log。
- `pnpm test`：
  - turbo 全量：mini-program **1 failed / 1452 passed**——失败点 `src/v2/pages-trade/campus/index.spec.ts:97` 超时 5000ms；
  - 孤立重跑该 spec：**6/6 通过（2.24s，目标用例 1.26s）**——与 R-33 记录的并行负载抖动为同一现象，非 override 引入回归；
  - admin 孤立补跑：**1085/1085 通过（71 文件，10.41s）**，退出 0。
  - 日志：test.log。

## 4. 边界与后续建议

- 本批 7 键全部为传递依赖 override；axios 1.20.0 对 @tarojs/cli 的兼容性已由 weapp/H5 双构建（type-check 链内）+ 全量 vitest 实测确认无回归。
- 残留 24 条可修项（seroval/proxy-addr/shell-quote/compression 等）建议下一批 override 窗口处理；无修复版项（decompress/git-clone）等 Taro 上游。
- 与新发现I-1/I-3（仓库无 .npmrc、audit 端点依赖显式 --registry）联动：本批 audit 验证仍依赖 `--registry=https://registry.npmjs.org`，npmmirror 源 audit 不可用问题未解。
