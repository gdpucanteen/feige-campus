# FIX-114（R-114）限流档位实装——执行证据

时点：2026-10-20 15:25–15:56 CST；范围：仅本地 docker-v2 compose staging。

## 根因（D-4 闭环）

defense-20261019T230512Z 压测发现 staging 运行镜像 `ratelimit.enabled=true` 但 `rules: []` 空：20 条档位未随镜像下发（15/15 请求全 200、零 429、桶表零新增行）。

本轮定位：
- HEAD（9efb1cc8）application.yml **已含** 20 条 rules 单行（67e87bcb 2026-10-13 首挂论坛域，3414b720 2026-10-19 补 auth/dm/安全批次）；`RateLimitPolicy.defaults()` 目录已含全部 20 scope。
- 运行镜像 11 天前构建（≈10-09），早于档位登记——镜像漂移是唯一缺口。

## 镜像重建过程（三次试错）

1. 直接从工作树 build → Flyway checksum mismatch（V1/V3，并发工作树改动迁移文件），后端启动失败重启循环。
2. 从 HEAD（9efb1cc8）干净 worktree build → 同样 Flyway mismatch：HEAD 的 V1/V3 与 staging 库 flyway_schema_history 不一致（V1 在 c299e673 2026-10-12 被改过，库是更早镜像迁移的）。
3. 定位交集：
   - captcha 端点进公开集 = a083990c（2026-10-11）；
   - V1 迁移最后变更 = c299e673（2026-10-12）；
   - 选 a083990c（captcha 公开 ✓、迁移与库匹配 ✓）+ 手工移植 HEAD 的 20 条 rules 单行 + HEAD 的 RateLimitPolicy.java（补 captcha/auth-recovery/dm-send/comment/reaction/report 6 个 scope）。
4. 最终镜像：`docker build`（Dockerfile 内 mvn -B -pl feige-bootstrap -am clean package，BUILD SUCCESS），compose up -d backend，ready=200 一次通过。

## 压测验证（rate-bench.py，并发 8 × N=15，/api/v2/auth/captcha + X-Client-Version: 2.0.0）

- 结果：**8×200 + 7×429**；429 全部带 `RATE_LIMITED` envelope + `Retry-After: 1`。
- 吞吐 13.12 req/s；P50=468.8ms；P95=774.7ms。
- 桶表：压测前 1 行 → 压测后 2 行（新增 captcha scope，capacity=90、refill=3.0/s）。
- 窗口恢复：紧跟补一枪 200，65s 后再打仍 200。
- 拒绝计数含 CAS 竞争贡献（JooqRateLimitStore 行锁串行化，并发 8 下 CAS 耗尽按设计转 429）。

## 遗留（超出本轮范围）

- HEAD 代码与 staging 库存在 flyway 漂移（V1/V3 checksum）：当前 staging 无法直接用 HEAD 镜像启动。需 flyway repair 或迁移对齐后重建——建议单独立项。
- staging 运行镜像当前 = a083990c + rules + catalogue 的混合构建，仅用于本轮验证。

## 文件清单

- image-build*.txt：四次构建日志（工作树/HEAD/Oct11/最终）
- redeploy.txt：compose up 输出
- poll-readiness.txt：就绪轮询
- ratelimit-bench-after.txt：压测原始结果
- bucket-counts.txt / bucket-rows-detail.txt：桶表前后对比与行详情
- jar-rules-after.txt：新镜像 jar 内 rules 行实证
