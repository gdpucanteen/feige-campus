# PMX-P1-13 证据：媒体删除链（D5=逻辑删除 + 保留期）

- 日期：2026-11-03
- 结论：**删除链代码在 HEAD 已闭环**；本卡补隐私政策措辞迁移（D5 要求的对外承诺一致）。

## 现状（HEAD + 本卡）

- 内容删除级联：`ContentApplicationService` → `MediaAccessPort.retireAfterContentDeletion` →
  `MediaApplicationService.retireAfterContentDeletion`：无任何存活引用才 `markedDeleted`
  并写 `retention_until`；有引用保持原位（幂等）。
- 回收：`MediaReclaimWorker` 定时调用 `reclaimExpired`，先 purge 行（CAS 并发闸）再删字节，
  单对象失败不拖累整轮；多副本同一行只删一次。
- D5 隐私政策：新增 `V142__privacy_media_retention_clause.sql`，仅对 **DRAFT 模板** 的
  PRIVACY_POLICY 追加“内容与媒体文件的删除”章节（写明：立即不可见 → 回收期仅审计 →
  期限后删除；受对象存储异步机制影响，字节可能在同步窗口内仍在桶中但平台不可访问）。
  已发布文本不被迁移静默替换（由管理员按模板重新起草发布）。U142 成对回滚。

## 读数

- `node scripts/v2/check-v2-migrations.mjs` → `{"migrations":142,"rollbacks":142,"problems":0}` 通过
- `node scripts/v2/check-schema-catalog.mjs` → 通过（无表结构变更）
- 既有媒体单测（HEAD）：`MediaApplicationTest.retireAfterContentDeletion` 系列已覆盖
  “仍有引用不退休 / 无引用才退休 / 重复删除幂等”。

## 未验证

- 生产对象存储桶生命周期与真实字节删除未实测（属 E3 外部证据）；回收 worker 的真实调度间隔
  与积压未在 staging 观测。
- 已发布隐私政策的历史文本需运营在协议管理页重新起草发布（迁移有意的安全边界）。

## 回滚

`U142` 去掉政策章节；媒体逻辑删除/回收代码回退即可（不涉及表结构）。
