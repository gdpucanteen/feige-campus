# S01 编辑器状态机与文档核心 — 切片审查报告

- 审查时间：2026-11-27（Asia/Shanghai）
- 审查人：低代码切片审查子代理 S01（只读审查，未修改任何业务代码/配置/测试，未执行 git 写操作）
- 审查范围：`apps/admin/src/v2/views/page-editor-v3/composables/useLowcodeDocument.ts`（1708 行）及其 spec、`diff.ts`、`user-templates.ts`、`context-menu.ts`、`fallback-canvas.ts` 中与文档状态相关部分、`index.vue` 中 commit/history/save/autosave/import-export/conflict/pageKey 行段（定向定位阅读，未通读 4448 行）
- 基线对照：`audit-findings/2026-11-27-lowcode-editor-review.md`（仅对照/推翻，不复述）

## 摘要块

```text
S01 范围：编辑器文档状态机（COW/history/dirty/autosave/导入导出/快捷键/批量事务/内存/性能/版本演进）。
结论：本片无 P0；P1 5 条、P2 13 条，共 18 条发现；其中新发现 16 条（含 2 条并入 S01-1 的同族缺口）、对旧结论实质修正/细化 2 条。
既有测试子集实跑：useLowcodeDocument.spec / diff.spec / user-templates.spec / context-menu.spec 共 106 例全绿。
关键修正 1：基线 P1-5 称 commit 路径"2~3 次序列化"，实测同步路径为 4 次全文档 stringify（比对 2 + 校验字节数 1 + byteSize 1）加 1 次注册表深扫；300 节点/99KB 文档同步小计 ≈1.24ms（Node 22.23.2，300 次均值）。
关键修正 2：50 步历史在 COW 下并非 O(history×doc)：结构估算 retained ≈ 1 份完整文档 96.6KB + 50 份被替换节点 ≈15.8KB；全量深拷贝对照为 4944.7KB。但 COW 只在"整节点/整容器替换"写路径下成立，嵌套层仍是共享引用。
关键风险：① COW 嵌套层（props/style 内对象数组、events、visibleWhen、action.config、binding.fieldMapping、region.layout、pageMeta.navigation）与旧快照共享引用，当前面板写路径均整包替换未触发，但属核心状态机防御缺口；② 导入 JSON 不重置服务端草稿身份、不比对 pageKey；③ autosave 单 localStorage key，无 pageKey/租户隔离、无多标签互斥、无陈旧过期；④ diff 不比较 actions/dataBindings；⑤ 保存动作无 dirty 守卫，空保存也落 append-only 修订。
正向确认：服务端 CAS 强校验（PagePublisher:86），草稿追加不存在静默覆盖远端；保存失败/409 保留本地编辑且 dirty 保持；批量对齐/分布/多选样式/多选删除/复制均单事务；导入形态校验、未知字段拒绝、字节/节点/深度限额在契约层生效。
跨片线索：服务端 CAS 与草稿身份边界交服务端切片；props/style 嵌套类型清单与面板就地写路径交面板/渲染切片；运行时读路径缓存属另一切片。
```

## 1. 审查方法与取证环境

- 静态阅读：composable 全文；`index.vue` 经 `Select-String` 定位 commit/history/save/autosave/conflict/pageKey/import/export/keydown/localStorage 后定向阅读行段。
- 既有测试实跑（本机，未改仓库测试）：

```text
命令：cd apps/admin; npx vitest run src/v2/views/page-editor-v3/composables/useLowcodeDocument.spec.ts
      src/v2/views/page-editor-v3/diff.spec.ts
      src/v2/views/page-editor-v3/user-templates.spec.ts
      src/v2/views/page-editor-v3/context-menu.spec.ts
结果：Test Files 4 passed (106)；Tests 106 passed；0 failed / 0 skipped
```

- 独立取证脚本（位于本代理工作目录，未写入仓库）：`s01-evidence/s01-evidence.mjs`，含 COW 共享引用层探针、嵌套污染复现、300 节点文档分阶段微基准、50 步历史内存对照；输出留存 `s01-evidence/benchmark-output.txt`。Node 22.23.2 / Windows 本机。
- 基准文档为合成数据：5 区域 × 60 节点 = 300 节点，6 actions、4 bindings，JSON 98,969 字节（基线报告所称 126KB 对应 60 actions 配置；本片基准以实测 99KB 为准）。

## 2. 发现清单

### S01-1 【P1｜新发现｜可执行证据】COW 嵌套层与历史快照共享引用，当前写路径未触发但核心状态机存在污染窗口

- **现象**：`cloneDocForEdit`（useLowcodeDocument.ts:177-188）只做浅拷贝：node 对象 `{...node}` 复制，但 `props`、`style`、`events`、`visibleWhen`、`actions[i]`、`dataBindings[i]`、`region.layout`、`pageMeta.navigation/share` 均与旧快照共享引用。探针实测（证据脚本 A1）：

```text
node.props                         sameRef=true
node.props.tags (嵌套数组)           sameRef=true
node.props.asset (嵌套对象)          sameRef=true
node.style                         sameRef=true
node.style.margin (嵌套对象)         sameRef=true
node.events[]                      sameRef=true
node.visibleWhen                   sameRef=true
action object                      sameRef=true
action.config (嵌套对象)            sameRef=true
binding object                      sameRef=true
binding.fieldMapping                sameRef=true
region.layout                      sameRef=true
pageMeta.navigation                sameRef=true
```

- **复现路径**（证据脚本 A2，已实跑）：克隆后在 draft 上对 `props.tags` 就地 `push('polluted')`、对 `style.margin.top` 就地改 999，旧快照同步被污染：

```text
路径X 旧快照 props.tags = ["a","b","polluted"]  (期望 ["a","b"]，被污染=true)
路径Y 旧快照 style.margin.top = 999  (期望 8，被污染=true)
合规路径（整包替换 props）旧快照未被污染=false
```

- **当前触发面**：已核对面板写路径——`updateNodeProps`（:923-928）、`updateNodeStyle`（:1021-1023、:1087）、`applyStyleToSelection`（:1554）均先复制容器再写；`setArrayItemValue`/`setObjectItemValue`（index.vue:3350-3362）构造新对象/新数组；动作 config 的 params/fieldMapping 来自 `JSON.parse` 或新建对象。**当前未发现就地改嵌套的线上路径**，故未造成已发生事故。
- **风险**：`cloneDocForEdit` 注释（:176）声称"复制会被写路径触碰的层级"，实际嵌套容器未复制。未来任一写路径（含面板新字段、拖拽、批量操作）就地 `push`/改嵌套对象，旧历史快照即被牵连污染，undo 回到旧步骤会看到已被改坏的内容，且无报错。
- **修复建议**：在 `cloneDocForEdit` 对 `props`/`style` 做深拷贝（或在 commit 边界对触碰子树统一深拷贝）；`action.config`、`binding.fieldMapping` 同口径；补一条机例：改嵌套数组/对象后断言旧快照引用与值均不变。
- **工作量**：1d（含回归机例）。**置信度**：共享层探针与污染复现已实跑；当前线上触发路径未穷尽（见未能验证 §5）。

### S01-2 【P1｜实质修正基线 P1-5｜可执行证据】commit 同步路径为 4 次全文档 stringify + 1 次深扫，旧结论"2~3 次序列化"偏少

- **旧结论**：基线 P1-5 称"每次编辑做 2~3 次全文档序列化"。
- **代码核实**（本片逐条计数）：
  1. `sameJsonValue`（useLowcodeDocument.ts:160-162）：`JSON.stringify(draft)` + `JSON.stringify(before)`，**2 次**；
  2. `validationReport` computed（:1709-1718）→ `validateLowcodePageSchema` 内字节数计算（page-schema-v3.ts:1036）：**1 次** stringify；
  3. `byteSize` computed（:1720）：**1 次** stringify + utf8 长度；
  4. `checkSchemaAgainstRegistry`（component-registry.ts:1471-1530）：逐节点查表深扫，无 stringify；
  5. 去抖旁路：预览发布 300ms 去抖后 `createLowcodePreviewMessage` 深克隆（preview-channel-v3.ts:41-46，1 次 stringify + 1 次 parse）；autosave 1s 去抖后 `toJson()` 1 次 stringify。
- **本机微基准**（300 节点 / 98,969 字节，Node 22.23.2，预热 20 次后均值 300 次，证据脚本 B）：

```text
1. cloneDocForEdit COW 浅拷遍历                0.007 ms
2. sameJsonValue（2× stringify 比对）          0.622 ms
3. 校验器字节数 stringify                       0.313 ms
4. byteSize computed stringify+长度             0.301 ms
5. 注册表深扫（逐节点查表）                     0.005 ms
6. 预览深克隆 stringify+parse（300ms 去抖）     0.462 ms
7. autosave/toJson stringify（1s 去抖）        0.245 ms
同步主线程小计（2 比对 + 校验字节 + byteSize + 深扫）≈ 1.240 ms
```

- **结论**：同步主线程序列化是 4 次而非 2~3 次；300 节点规模 ≈1.24ms 可接受，随节点数线性放大；1000 节点估算 ≈4ms 量级（裸 Node，不含 Vue 代理与渲染，见未能验证）。
- **修复建议**：`byteSize` 与校验器字节数合并为一次 stringify；`sameJsonValue` 可缓存上一版 JSON 哈希跳过未变比较；校验按选区/增量执行。
- **工作量**：2d。**置信度**：基准可复跑；Vue 深响应代理与渲染开销未计入。

### S01-3 【P1｜新发现｜可执行证据】导入 JSON 不重置服务端草稿身份，也不校验 pageKey 与当前方案匹配

- **现象**：`onImportJson`（index.vue:2186-2203）成功后仅 `editor.loadFromJson(...)` + `syncMetaDrafts()`；`serverPageId` / `serverVersion` / `serverRevision` 保留导入前的值。`loadFromJson`（useLowcodeDocument.ts:1728-1750）只跑 `validateLowcodePageSchema` 形态校验，不比对 pageKey 是否属于当前方案、不查注册表。
- **后果**：导入另一 pageKey 的草稿后，文档身份与草稿身份错位；点保存时 `appendPageDraft` 携带旧 pageId 与陈旧 expectedVersion，服务端 precheck 比对 schema.pageKey 与模板头 pageKey（V2AdminOperationController.java:352-356）不符即拒绝，或 CAS 409；用户只看到笼统"保存失败"，无法判断是身份错位还是并发冲突。
- **修复建议**：导入成功后清空 `serverPageId/serverVersion/serverRevision`（按新草稿走 createDraft），或在导入门禁中比对 pageKey 并明确提示"导入内容属于另一页面，将另存为新方案"。
- **工作量**：0.5d。**置信度**：前端路径已核实；服务端拒绝行为为静态阅读 controller，未跑 staging 实测。

### S01-4 【P1｜新发现｜可执行证据】autosave 单 localStorage key：无 pageKey/租户隔离、无多标签互斥、无陈旧过期

- **现象**：
  - key 为固定常量 `feige-lowcode-v3-autosave`（index.vue:4159），payload（:4336-4342）含 `schema/serverPageId/serverVersion/serverRevision/savedAt`，**不含 pageKey、不含租户标识**；
  - `readAutosave`（:4346-4355）不校验 savedAt 时效、不校验归属；`restoreAutosave`（:4399-4412）恢复前只经 `loadFromJson` 形态校验；
  - 全文件 grep 无 `storage` 事件监听 / BroadcastChannel 互斥（仅两处注释命中），多标签页最后写入覆盖先写入。
- **后果**：① 两个标签页编辑不同页面，autosave 互相覆盖，先关闭的标签页本地编辑无法恢复；② 同浏览器切换管理员/租户后，上一会话的 schema 可被恢复到当前会话（形态校验不验租户归属），随后保存才在服务端 403/404 暴露；③ 陈旧草稿无过期窗口，数天前的内容仍会弹恢复横幅。
- **修复建议**：localStorage key 按 tenant + pageId（或 pageKey）分桶；payload 存 pageKey，恢复前与当前路由比对；监听 `storage` 事件处理跨标签覆盖；增加 savedAt 过期窗口（如 7 天）。
- **工作量**：1d。**置信度**：前端代码已核实；跨租户实际可见性取决于管理端部署形态（共享浏览器/换账号），未实测。

### S01-5 【P1｜新发现｜可执行证据】diff 模块不比较 actions 与 dataBindings，修订对比对动作/绑定变更"不可见"

- **现象**：`diff.ts:45-66` 节点指纹只含节点自身 props/style/events/visibleWhen（排除 children）；`settingsChangedOf`（:88-105）只比对页面级键；`actions`、`dataBindings` 既不在指纹也不在摘要。`diff.spec.ts` 8 例全部围绕节点/设置，无动作/绑定用例。
- **后果**：两个修订之间仅改了动作 config（跳转目标/参数）或数据绑定增删改时，修订对比面板显示"无差异"；运营在"看清楚再回滚"的承诺下看不到这部分变更，回滚判断缺信息。
- **修复建议**：指纹/摘要增加 actions（id+actionType+config 哈希）与 bindings（sourceId+targetNodeId+fieldMapping 摘要）；补对应 diff 机例。
- **工作量**：0.5d。**置信度**：代码与测试矩阵已核实。

### S01-6 【P2｜新发现｜可执行证据】moveToEdge 一次"置顶/置底"产生 N 条独立撤销记录

- **现象**：`moveToEdge`（index.vue:2116-2124）循环调用 `editor.moveNode(nodeId, direction)`；而 `moveNode`（useLowcodeDocument.ts:802-814）每次调用都是一条独立 `commit`。注释自称"共用一条撤销链的多次提交"，实际每条都是独立历史项。
- **后果**：同级 20 个节点点一次"置顶"，历史栈多出 20 步；撤销需逐兄弟节点回退，与"置顶一步完成"的操作语义不符。
- **修复建议**：composable 增加单事务命令 `moveNodeToEdge`（一次 commit 内完成 splice 到首尾），或复用 `moveNodeTo` 一次落点。
- **工作量**：0.5d。**置信度**：代码已核实。

### S01-7 【P2｜新发现｜可执行证据】保存动作无 dirty 守卫，干净状态下空保存也落 append-only 修订

- **现象**：`saveDraft`（index.vue:4075-4083）与 `persistDraft`（:3996-4073）均不检查 `dirty.value`；工具栏保存按钮 disabled 条件仅 `saving || !selectedPageRoute`（:89）；Ctrl+S 处理器（:1991-1996）同样不查 dirty。
- **后果**：干净文档下点保存/按 Ctrl+S 仍发起 create/append；append 路径服务端修订号线性递增（PagePublisher:88），空修订稀释修订列表；服务端 replay 指纹幂等只能挡完全相同的重复请求，挡不住"打开即保存"的空修订。
- **修复建议**：`persistDraft` 入口 `if (!dirty.value) return`；按钮 disabled 条件叠加 `!dirty`。
- **工作量**：0.25d。**置信度**：代码已核实；服务端是否另有空修订过滤未查（跨片线索）。

### S01-8 【P2｜新发现】409 选择保留本地后乐观锁版本陈旧，重试无自愈路径

- **现象**：409 处理（index.vue:4048-4067）：确认→重读服务端草稿；取消→保留本地，但 `serverVersion` 不更新。再次保存仍带旧 `expectedVersion`，服务端 `template.version() == expectedVersion` 不匹配（PagePublisher.java:86-87）再次 409。
- **后果**：用户在"保留本地"后陷入 409 循环，必须手动重读或刷新页面才能继续；界面未提示"本地版本已过期，需重读或另存"。
- **修复建议**：409 后提供明确分流（重读 / 以本地为准另存为新方案）；重试前可先 `headDraft` 拉取最新版本比对。
- **工作量**：0.5d。**置信度**：代码已核实；真实并发两人编辑场景未实测（见未能验证）。

### S01-9 【P2｜新发现】撤销/重做/历史跳转不恢复选区与画布滚动位置

- **现象**：`undo`/`redo`/`restoreTo`（useLowcodeDocument.ts:353-403）仅 `pruneSelection` 清除已死节点 id；历史条目不记录步骤产生时的 `selectedNodeIds`/选区集合；`index.vue` 无滚动位置快照（grep 仅 :3295 一处属性面板回顶）。
- **后果**：多层撤销后属性面板跳到残留主选中，画布滚动位置不变，定位上下文丢失；多选撤销后多选集合不恢复。
- **修复建议**：历史条目附带选区快照，undo/redo/restoreTo 一并恢复；滚动位置由画布层记录并恢复。
- **工作量**：1d。**置信度**：代码已核实。

### S01-10 【P2｜新发现】快捷键处理器缺 IME 组合态守卫

- **现象**：`onKeyDown`（index.vue:1973-2067）仅按 target 标签（INPUT/TEXTAREA/SELECT/contentEditable）判定 typing，未检查 `event.isComposing` 或 `keyCode === 229`。输入框内 Ctrl+Z/Y/A/D/C/V 已放行原生；但非输入目标上的 IME 组词事件（`Process`/229）未排除，组词期间 Ctrl+Z 极端情况下可能触发画布撤销。另注：Ctrl+S 在 typing 中也被拦截保存（:1991-1996，有意设计），输入框内不会触发浏览器默认保存，但会发起一次保存请求。
- **修复建议**：所有 mod 分支前置 `if (event.isComposing) return`；补充 IME 组词序列机例。
- **工作量**：0.25d。**置信度**：代码已核实；真机 IME 序列未实测。

### S01-11 【P2｜新发现】方向键微调（nudge）逐次提交，不做 coalesce

- **现象**：`nudgeSelected`（useLowcodeDocument.ts:1619-1627）调用 `applyStylePatches` 时不传 coalesceKey；按住方向键连移，每按一次一条独立历史记录。对照样式拖动/颜色修改有同键合并（:1558、:1296-1300 机例）。
- **后果**：连续微调产生一条一步撤销，撤销粒度与操作语义不符。
- **修复建议**：nudge 按方向 + 短时间窗合并为一条历史。
- **工作量**：0.5d。**置信度**：代码已核实。

### S01-12 【P2｜新发现】导入门禁只跑 schema 形态校验，未跑注册表校验

- **现象**：`loadFromJson`（:1735）仅 `validateLowcodePageSchema`；`checkSchemaAgainstRegistry` 只在 `validationReport` computed（:1714）中按需执行。导入未登记组件类型/不兼容组件版本的 JSON 可先进入编辑器，面板稍后标红；此时文档已载入、历史已清空。
- **修复建议**：`loadFromJson` 同步跑注册表检查，不合法整体拒绝并给出可读原因。
- **工作量**：0.25d。**置信度**：代码已核实。

### S01-13 【P2｜基线 P2-9 细化补充】已有草稿仍可改 pageKey，且一次下拉改动产生两条撤销记录

- **现象**：`onPageKeyChange`（index.vue:2227-2239）连续 `updatePageKey` + `updatePageMeta` 两次 commit；已有草稿时下拉未禁用。基线已记"下拉应只读"；本片补充：双 commit 放大历史噪音，且 route 字段随 pageKey 被覆盖。服务端 precheck 拦截错配（controller:355-356），前端无前置提示。
- **修复建议**：已有草稿时 pageKey 只读；确需切换走"另存为新方案"。
- **工作量**：0.5d。**置信度**：代码已核实。

### S01-14 【P2｜新发现】用户模板 localStorage 全局单 key，无租户/页面隔离，载入仅形状守卫

- **现象**：`user-templates.ts:26` key 固定 `feige-lowcode-v3-user-templates`；`loadUserTemplates`（:40-57）只校验 name/componentType/node 形状，不校验组件是否仍登记、版本是否兼容；`persistUserTemplates`（:59-65）配额/写入失败静默 catch。
- **后果**：下线组件的模板插入时才报错；换账号/租户后旧模板仍可见；配额写满无任何提示。
- **修复建议**：模板条目带注册表校验与租户命名空间；写失败给一次可见提示。
- **工作量**：0.5d。**置信度**：代码已核实。

### S01-15 【P2｜新发现】版本演进仅小版本标签抬升，无字段级迁移；pre-3.0 草稿无升级路径

- **现象**：`upgradeSchemaVersion`（page-schema-v3.ts:335-343）只按特征把 3.0 抬到 3.1/3.2；validator（:723-725）拒绝其他 schemaVersion，错误文案提示"升级必须走 schema migration"，但编辑器/契约层无迁移函数；仓库内未发现 v1/v2→3.x 迁移代码。未知字段由 `rejectUnknownFields` 直接判失败（:721），不剥离、不丢弃。
- **后果**：若历史库存在 pre-3.0 草稿，载入即被拒，且无出路指引；3.0→3.2 之间若发生字段改名，旧字段会以未知字段失败而非迁移保留。
- **修复建议**：先确认线上是否存在 pre-3.0 草稿；有则补迁移层，无则在载入错误文案中给出可操作出路。
- **工作量**：0.5d（视存量）。**置信度**：仓库静态核实；DB 存量未验证。

### S01-16 【P2｜新发现｜可执行证据】历史机/冲突/自动保存关键路径存在测试缺口矩阵

- **既有覆盖**（spec 标题矩阵核实）：composable 76 例覆盖增删改、同键合并、脏态、绑定搬运、深度/对齐/分布、restoreTo 标签对齐；`index.spec.ts` 覆盖保存成功/append 乐观锁、409 保留本地、409 重读、autosave 写入与清除、autosave 恢复续锁、导入非法/合法 JSON、历史跳转。
- **缺口**（本片逐条核对无对应机例）：
  1. 50 步 MAX_HISTORY 淘汰后 canUndo/canRedo 与 savedSnapshot 比较是否正确；
  2. undo 之后新 commit 清空 future（分叉截断）；
  3. 409 取消保留本地后再次保存仍 409 的陈旧锁行为；
  4. autosave 跨 pageKey/跨标签覆盖、陈旧 savedAt 恢复；
  5. 导入后 serverPageId/serverVersion 保留错位；
  6. 撤销后选区/滚动不恢复（现状行为锁定机例）；
  7. 保存失败（网络中断/500）后 dirty 与本地编辑保留。
- **修复建议**：按上表补机例；其中 1/2/5 应随对应修复一并落地。
- **工作量**：1d。**置信度**：spec 标题与代码路径已核实。

### S01-17 【P2｜新发现，并入 S01-1】pageMeta.navigation/share 与 region.layout 在 COW 中共享引用

- **现象**：探针 A1：`pageMeta.navigation` sameRef=true、`region.layout` sameRef=true。当前写路径 `updatePageMeta` 整块替换 navigation/share（:1124、:1128），region.layout 无写路径；属 S01-1 同族潜伏缺口。
- **修复建议**：并入 S01-1 的深拷贝口径统一处理。**工作量**：0（并入）。**置信度**：探针实测。

### S01-18 【P2｜新发现，并入 S01-1】动作 config 嵌套对象共享引用

- **现象**：探针 A1：action object sameRef=true、config sameRef=true。`upsertAction`（:1313）`{...actions[index], actionType, config}` 浅拷；当前 params 来自 `JSON.parse` 新对象、fieldMapping 新对象，暂无就地污染；但 config 内其他对象字段若被面板复用引用，历史快照会被牵连。
- **修复建议**：upsertAction 深拷 config；并入 S01-1 回归机例。**工作量**：0.25d。**置信度**：探针实测；面板复用面未穷尽。

## 3. 状态转换矩阵（用户操作 → dirty / history / autosave / 服务端交互）

| # | 用户操作 | dirty | history / future | autosave(localStorage) | 服务端交互 |
|---|---------|-------|------------------|------------------------|-----------|
| 1 | 实例化模板 / 载入服务端草稿 / 409 重读 | false（loadFromJson 重置 savedSnapshot） | history 清空、future 清空 | clearAutosave | 载入草稿：GET headDraft；实例化：无请求 |
| 2 | 面板改属性（同键连改，coalesce 命中） | true | 合并进当前步骤，不新增历史项；future 不清理（undo 后首键已重置合并键） | 1s 去抖后 writeAutosave | 无 |
| 3 | 面板改属性（不同键/新操作） | true | push history，future 清空（分叉截断） | 1s 去抖后 writeAutosave | 无 |
| 4 | undo | 按 `page.value !== savedSnapshot` 引用比对 | pop history → future 入栈；lastCoalesceKey 清空 | watch page 触发去抖写 | 无 |
| 5 | redo | 同上 | pop future → history 入栈；lastCoalesceKey 清空 | 同上 | 无 |
| 6 | 历史跳转 restoreTo | 同上 | 截断分叉，跳过步骤转 future | 同上 | 无 |
| 7 | 保存草稿成功 | false（markSaved 存快照引用） | 保留 | clearAutosave | createDraft / appendPageDraft，回执回写 pageId/version/revision |
| 8 | 保存失败（网络中断/500） | true，本地编辑保留 | 不变 | 保留 | 请求已发，错误提示可见；不丢本地 |
| 9 | 409 冲突 → 取消保留本地 | true，本地保留 | 不变 | 保留 | 409；serverVersion 保持陈旧（S01-8） |
| 10 | 409 冲突 → 确认重读 | false（loadFromJson） | history 清空 | clearAutosave | GET headDraft，版本推进到重读到的 version |
| 11 | 导入 JSON（确认后） | loadFromJson 重置为 false | history/future 清空 | watch 触发去抖写；草稿身份未重置（S01-3） | 无请求；下次保存身份错位风险 |
| 12 | 载回历史修订/保存点 | true | history 清空 | watch 触发去抖写 | GET revision；续用快照时乐观锁 |
| 13 | 批量对齐/分布/多选样式/多选删除/多选复制 | true | 单事务一条历史 | 同上 | 无 |
| 14 | 置顶/置底（moveToEdge） | true | N 条独立历史（S01-6） | 同上 | 无 |
| 15 | 卸载/关闭页面 | — | — | 去抖未到期立即 writeAutosave（dirty 时） | 无 |

## 4. 对基线结论的修正与推翻

1. **修正 P1-5（序列化次数）**：基线称"2~3 次序列化"。本片实测同步 commit 路径为 **4 次全文档 stringify**（sameJsonValue 2 + 校验器字节数 1 + byteSize 1）加 1 次注册表深扫；另有去抖旁路预览深克隆 1 次（stringify+parse）、autosave 1 次。300 节点同步小计 ≈1.24ms（裸 Node 22.23.2）。
2. **量化历史内存代价（基线未给数值）**：COW 下 50 步历史 retained ≈ 1 份完整文档 96.6KB + 50 份被替换节点 ≈15.8KB；全量深拷贝对照 51 份 ≈4944.7KB（O(history×doc)）。COW 结构共享成立的前提是写路径整容器替换；嵌套层共享引用见 S01-1。
3. **核实并保留基线 P1-9 的方向，补充边界**：409 后"重读丢弃本地"路径属实；本片补充"保留本地"后乐观锁陈旧、重试仍 409、无自愈分流（S01-8）。服务端 CAS 强校验，草稿追加不存在静默覆盖远端（PagePublisher.java:86-87、91-95）。
4. **基线 P2-3（模板 localStorage）细化**：除配额静默外，本片补充无租户/页面隔离与注册表形状守卫缺口（S01-14）。

## 5. 未能验证

- **浏览器真机行为**：多标签页 `storage` 事件、localStorage 配额写满实际表现、真实 IME 组词序列下的快捷键行为，均未在浏览器实测；结论基于代码静态阅读与 Node 脚本。
- **并发冲突实测**：两人同时编辑同一草稿的 409 时序、重读后版本推进，未在 staging 复现；服务端 CAS 行为为代码阅读（PagePublisher.submitRevisionInternal:81-98）。
- **Vue 响应式开销**：微基准为裸 Node 22 合成对象，未计入 Vue 3 深响应代理、computed 依赖追踪与画布渲染开销；1000 节点放大估算为线性外推。
- **服务端存量数据**：DB 中是否存在 pre-3.0 schemaVersion 草稿、是否存在空修订，未查询数据库。
- **面板就地写路径穷尽**：本片核对了属性/样式/数组/对象/动作/绑定主路径；面板中未发现的间接就地改嵌套（如第三方选择器回传引用对象）未逐字段穷尽。
- **预览通道降级**：BroadcastChannel 未连接时的 fallback 画布状态机属渲染/预览切片，本片未深入。

## 6. 本片验收标准

1. COW 回归机例：修改 props/style 内嵌套对象/数组后，断言旧历史快照的引用与值均不被污染（覆盖 S01-1/S01-17/S01-18）。
2. 历史机例：连续提交超过 50 步后 canUndo 边界正确；undo 后新 commit 必须清空 future；restoreTo 后标签与步骤对齐（现有 :205 例保留）。
3. 导入门禁：导入后服务端草稿身份被重置，或 pageKey 与当前方案比对通过并给出可读提示；未登记组件类型整体拒绝。
4. autosave：key 含租户/页面维度；恢复前校验 schema + 归属 + 时效；跨标签覆盖有明确处理。
5. 性能门禁：300 节点单次 commit 主线程 ≤8ms；1000 节点 ≤10ms（沿用基线预算）；commit 路径 stringify 次数可被机例断言，缓存命中后不做全量比较。
6. 保存守卫：dirty=false 时不发起草稿写请求；409 保留本地后界面给出重读/另存明确分流。
7. 测试缺口矩阵（S01-16 七项）逐条补例或显式登记为已知限制。

## 7. 跨片线索

- **服务端切片**：草稿 CAS、append-only 修订号、pageKey precheck、空修订过滤边界在 `V2AdminOperationController.java:300-370` 与 `PagePublisher.java:81-159`；本片仅核到 editor 调用边界。
- **面板/渲染切片**：props/style 嵌套对象/数组字段清单来自 `component-registry.ts` 与 `panel.ts`；是否存在未核对的就地写引用，需面板切片结合组件字段类型确认。
- **运行时切片**：读路径缓存、schema 解析缓存属基线 P1-4 另一切片；本片性能数字不含运行时渲染。
