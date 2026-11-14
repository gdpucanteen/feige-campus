# GAPq2 补缺审查报告

- reviewer: GAP@wave1
- 范围: `_inventory/GAPq2.txt` 151 个文件（mini-program V2 小程序端：mini-infra、i18n、lowcode 渲染/动作/数据/运行时、pages feedback/rewards、payments、services/api）
- 方法: 只读；start=0 的文件全量逐行读完；start>0 的续读文件从 start+1 读到末行；41 个续读文件 start>=actual（前序已覆盖全部现存活行，本批复核确认文件已缩短）；2 个续读文件（security/index.spec.ts 386-393、security/index.vue 537-719）本批补读尾部。
- 回读抽样: 3 条 finding 均已二次打开文件核对原文（client.ts:627、payment-flow.ts:48、admin.ts:169/218）。

## 结论

本批 151 文件全部读到末行，未发现 P0/P1/P2 阻断缺陷。代码注释密度极高，契约口径、失败降级、幂等键、401 单飞刷新、缓存隔离、租户字段拒绝等关键路径均有显式设计说明与对应测试。3 条 P3-info 观察见 findings.csv，均非缺陷。

## 重点观察

1. `services/api/client.ts`：401 三分类（refresh/clear/surface）、H5 跨标签刷新租约、临期主动刷新、写操作幂等键复用、schoolId 递归拒绝——闭环完整，测试覆盖到弱网不清会话分支。
2. `payments/payment-flow.ts`：按 bizKey 复用支付单、WALLET 渠道不调收银台、收银台参数不合法如实回落 intent-only 不伪造调起。
3. `lowcode/render/LowcodeNode.vue` + 组件族：分发器白名单事件转发、未知组件受控占位、容器递归冒泡、编辑器壳层 drag/resize 手柄均有 mount 测试钉住。
4. 续读文件中 41 个 start>=actual：文件自前序审查后已缩短（如 errand-order/index.vue 原 2205 行现 2092 行），前序已读全部现存活行，无需补读。

## 产物清单

- `GAPq2-报告.md`（本文件）
- `GAPq2-ledger.csv`（10 列，151 行 + 表头）
- `GAPq2-findings.csv`（3 条 P3-info）
