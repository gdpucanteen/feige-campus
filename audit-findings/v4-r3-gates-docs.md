# V4-R3 复审报告：门禁脚本 / 模板库 / 文档校准（只读复审）

> 复审对象：`git diff 20ce366..HEAD -- scripts/ docs/ .env.example README.md AGENTS.md apps/admin/src/views/page-builder packages/page-renderer-schema server/feige-common`
> 涉及提交：`0da9d39`（编辑器遗留+门禁修正+文档校准）、`9167c56`、`6cfd481`（后端/小程序修复波，仅对照用）
> 复审方式：只读（Read/Grep/git 只读命令/只读 node 内联分析）。未修改任何项目文件，本报告为唯一写入物。
> 复审日期：2026-09-10

---

## T1 check-primitive-null.mjs（security-gate 规则 5 新实现）

**结论：通过，带 3 条备注（盲区已量化、无 fixture、注释与实现不符）。**

### 1.1 跳过面（盲区）量化 —— 全量只读复算

以脚本自身逻辑（同 regex、同解析路径）对 `server/` 全部 907 个 .java 复算：

| 模块 | getter-null 比较总数 | 完整解析到字段（evaluated） | 被跳过（盲区） | 跳过率 |
|---|---|---|---|---|
| feige-service | 315 | 283 | 32 | 10.2% |
| feige-web | 109 | 45 | 64 | **58.7%** |
| feige-common | 8 | 0 | 8 | 100% |
| **合计** | **432** | **328** | **104** | **24.1%** |

- 328 条 evaluated 全部解析为**非基本类型**字段（Integer/Long/BigDecimal/String 等），**0 条基本类型违规**——当前代码库该检查无可报内容，与"包装类型判空属正常防御"的设计声明一致。
- 跳过原因构成（104 条）：
  - `var` 声明接收者（`resolveReceiverType` 只认 `Type var` 形态）：12 条（PaymentServiceImpl 9、AIController 3）；
  - **同文件嵌套 DTO 类不在 classIndex**（classIndex 仅按文件名索引顶层类；AdvDTO/SavePageRequest/UpdateProfileRequest/SendSmsResponse/WechatConfigRequest/BadgeDTO/LoginRequest/InfoCardDTO 等 Controller 内嵌 DTO 全部不可解析）：约 60 条——这是 feige-web 跳过率高达 58.7% 的主因；
  - 接收者声明找不到（跨文件/方法链中间变量等）：20 条；
  - 类内找不到字段（**含继承字段场景**：`e.getMessage()` → `BusinessException.message` 实际继承自 `Throwable`，脚本只查 BusinessException.java 本体，必然跳过）：7 条。
- **继承字段场景确认是盲区**（宁漏勿误符合设计，但 fixture 未覆盖，见 1.3）。
- classIndex 简单类名冲突：server/ 下有 **4 组重名简单类名**，脚本采用"后者覆盖"策略（注释已自认）。当前 0 条 evaluated-to-primitive，误报未实际发生；理论误报需"错指向的类恰有同名基本类型字段"，概率极低。

### 1.2 性能

`node scripts/check-primitive-null.mjs` 实测 **0.21s**（含 907 文件 walk 与逐匹配二次读类文件）。无性能问题。

### 1.3 真阳性 fixture —— **不存在**

全仓无任何 fixture/测试引用该脚本（仅 security-gate.sh 调用；无 `__fixtures__`、无 `*primitive*` 测试）。继承字段、`@TableField(type=...)`（同行业注解声明，正则按 `private ... field [;=]` 全文匹配可命中，但无用例证明）、增强 for 等场景**均无用例锁定**。建议后续补 3 个 fixture：继承字段（应跳过）、同文件嵌套 DTO 接收者（应跳过或解析）、真 `int` 字段判空（应 FAIL）。

### 1.4 注释与实现不符（低）

脚本头注释（L55）与 `resolveReceiverType` 文档声称"增强 for 均可命中"，但声明前瞻字符集为 `[,)=;]` **不含 `:`**——`for (Foo bar : list)` 声明实际不可命中（静默跳过）。属注释失真，不影响"宁漏勿误"语义。

### 1.5 兜底有效性

脚本头"真·基本类型与 null 比较是编译错误，规则 10 mvn compile 兜底必拦"——成立（`primitive == null` 在 javac 报 incomparable types）。规则 5 降级为"启发式前置过滤 + 编译兜底"的组合是合理的。

---

## T2 security-gate.sh 规则 9 重写（@PublicApi + @PostMapping 必须有 @RateLimit）

**结论：规则本身验证通过；豁免清单 1 处理由不精确（MEDIUM-LOW）。**

### 2.1 全仓 @PublicApi POST 端点清单（逐个核对）

`grep -rln @PublicApi` 命中 11 个文件，其中 Controller 实际使用 6 个：

| Controller | @PublicApi 端点 | @RateLimit | 规则 9 判定 |
|---|---|---|---|
| AuthController | POST wx-login / sms/send / phone-login / refresh / admin/login / admin/2fa/verify（共 6 个 POST） | 全部有（ip, 5~10 次/60s；2fa/setup 为 user key 但非 PublicApi） | PASS |
| ContentController | 仅 GET（/home、/schools、/plates） | — | PASS |
| AnnouncementController | 仅 GET /list | — | PASS |
| SensitiveWordController | 仅 GET /list | — | PASS |
| WeChatController | 无 @PublicApi | — | PASS |
| PaymentController | **POST paySuccess(125) / refundSuccess(163) / transferSuccess(202) / virtual/callback(237)** 共 4 个 | 无 | 被文件级豁免跳过 |

以门禁 awk 原文**逐文件**模拟（注：多文件合并跑会因 NR 跨文件累加输出错误行号；门禁实现是每文件一次 awk，正确）：仅 PaymentController 4 处命中，其余全 PASS，与上述清单一致。

### 2.2 豁免理由核对 —— 3/4 成立，1/4 不精确

- `paySuccess` / `refundSuccess` / `transferSuccess`：`PaymentCallbackIpFilter.isPaymentCallbackEndpoint`（security/PaymentCallbackIpFilter.java:78-84）恰好覆盖这 3 个 URI，prod 未配 `PAYMENT_CALLBACK_IP_WHITELIST` 拒绝启动 + SDK 验签。"回调不可限流 + IP 白名单 + 验签"理由**成立**。
- **`/v1/payment/virtual/callback`（PaymentController:236）不在 PaymentCallbackIpFilter 的 URI 清单中**——豁免注释"由 PAYMENT_CALLBACK_IP_WHITELIST + 验签保护"对该端点只对了一半：**仅有微信支付 SDK 验签**（`verifyAndParseNotification` + mchid/appid/currency 校验，验签失败 401），无 IP 白名单。安全性尚可（伪造请求打不到业务逻辑），但注释夸大了防护面。建议：把 virtual/callback 加入 IP 过滤器 URI 清单，或修正豁免注释为"仅验签"。
- 次要备注：豁免按文件名 `*/PaymentController.java` 整文件跳过——未来若在该 Controller 新增非回调的 @PublicApi POST，门禁会静默放过；`break` 使门禁只报第一个违规文件（可接受）。
- 次要备注：门禁 grep 不排除 src/test（WebSecurityCoverageTest 内有 @PublicApi 嵌套类，当前无 @PostMapping 不触发，无害）。

### 2.3 相关联动核对

check-public-api.mjs 新增 `/actuator/prometheus` 豁免：nginx.conf 两个 server 块均确有 `location ^~ /actuator`（公网 404），监控走容器网内直连 —— 豁免注释与事实一致。

---

## T3 规则 5 与 AnnouncementServiceImpl:123

**结论：业务代码未被改动，"去掉 null 判断"未发生；保留判断是正确的。**

- `git log`/`git diff 20ce366..HEAD`：AnnouncementServiceImpl 自 20ce366 起**零改动**（最后修改为 e59da45）。
- 现行实现（impl/AnnouncementServiceImpl.java:123-125）：
  ```java
  if (announcement.getType() != null) {
      wrapper.set(Announcement::getType, announcement.getType());
  }
  ```
  更新走 `LambdaUpdateWrapper.set`（非实体 `updateById`）。实体 `Announcement.type` 为 **Integer（包装类型）**（entity:34）。
- "不带 type 的更新把列置 NULL"的担忧结构上**成立**：若去掉守卫，`wrapper.set(type, null)` 会无条件把列写 NULL（wrapper 语义）。因此守卫是必要的 Mass Assignment 防御，脚本将其识别为包装类型判空并跳过——规则 5 的修复方式（换检查器而非改业务码）正确。

---

## T4 140 条孤儿 i18n key 删除

**结论：通过。抽样零引用无误，四语言一致性程序化验证通过。**

- 删除量核对：4 个 messages*.properties 各删 35 行 key（80 → 45），合计 **140**，与声称一致。
- 抽样 10 条（user.already_exists、user.password_incorrect、user.token_expired、rate_limit.api、ws.auth_failed、plate.not_found、comment.not_found、order.refund_failed、ai.service_unavailable、user.school_not_selected）：`git grep` 在 **20ce366（删除前）** 与 HEAD 两点均为 **0 个引用文件**（server Java/apps/packages/scripts，排除 i18n 文件本体）——"删除前引用为 0"的核查无误。
- 四语言一致性：程序化比对 4 个文件 key 集合，各 45 key、**集合完全一致、无重复键**。
- ErrorCode.messageKey 与保留 key 的对应关系完好（抽查 user.not_found/content.not_found/order.not_found 等均在）。

---

## T5 HTTP_STATUS_MAP 删除 4 条（10005/10008/20006/30001）

**结论：通过，删除安全（死条目清理）。**

- 这 4 个码**早已不在 ErrorCode 枚举**（USER_MUTED/TOKEN_EXPIRED/PLATE_NOT_FOUND/COMMENT_NOT_FOUND 在 20ce366 之前的提交中已移除）；全仓无 `new BusinessException(10005|10008|20006|30001...)` 原始码构造，前端（apps/packages，排除 node_modules）对这 4 个业务码无任何特判——**已无人能产生这些 code**。
- `ErrorCode.fromCode`（未知码回退 SYSTEM_ERROR）**在生产代码中已无调用方**（仅枚举/注释引用）；GlobalExceptionHandler 按 BUG-3 修复直接用 `e.getErrorCode()`，不走 fromCode 反查。
- 假设性兜底路径存在且确定：若未来出现未映射码，`resolveHttpStatus` 按前缀降级（1xxxx→400 等），不会 NPE/500。
- 对应 i18n key（user.muted/user.token_expired/plate.not_found/comment.not_found）同批删除，与 ErrorCode 现状对齐，无悬空 messageKey。

---

## T6 usePageTemplates QuotaExceeded 修复

**结论：修复本身正确；跨标签页丢失更新窗口仍在（修复范围外，登记不修）。**

- 保存路径（usePageTemplates.ts:107-118）：`unshift → persistTemplates → 失败则 shift() 回滚 + ElMessage.error`。`unshift` 到 `shift` 之间**无 await**，单标签页内是同步原子区，不存在交错窗口；回滚 `shift()` 恰好移除刚插入的 index 0 元素，语义正确。失败不再假成功。
- removeTemplate（:123-129）：删除在内存生效后持久化失败仅警告"删除仅本次会话生效"——**准确**（刷新后模板从 localStorage 复现）。且删除场景 setItem 载荷变小，真实配额失败几乎不可能，最可能的失败是隐私模式存储禁用，与文案吻合。微小瑕疵：saveAsTemplate 失败文案固定为"空间不足"，而 catch{} 无法区分 SecurityError（存储被禁）与 QuotaExceededError——文案级瑕疵。
- **跨标签页窗口（任务点名场景）**：`usePageTemplates()` 每次调用各自 `ref(loadStoredTemplates())` 挂载快照，且**无 `storage` 事件监听**。两个标签页同时保存模板为 last-writer-wins：A 页保存 [T2,T1] 落盘后，B 页（快照仍 [T1]）保存 [T3,T1] 直接覆盖，**T2 静默丢失**（刷新后消失）。此为修复前即存在的行为，本次修复未涉及也未声称覆盖；建议登记为已知限制（修复方向：storage 事件同步或写前重读合并）。
- 测试缺口：usePageTemplates.spec.ts 覆盖校验失败/空名称两条路径，**未覆盖持久化失败回滚**（可 spy localStorage.setItem 抛 QuotaExceededError）。

---

## T7 四入口容量预检（MAX_BLOCKS=100）

**结论：通过。整页替换计数口径正确（按新页面块数，非 现有+模板数）。**

`checkBlockCapacity`（usePageEditor.ts:316-325）：`total = replacing ? count : blocks.length + count`。

| 入口 | 调用点 | 口径 |
|---|---|---|
| addBlock（拖拽/点击添加） | usePageEditor.ts:328 | 追加：blocks.length+1 ✓ |
| duplicateBlock / pasteBlock | :365 / :423 | 追加：+1 ✓ |
| applyTemplate（预置系统模板，整页替换） | :384 `checkBlockCapacity(newBlocks.length, true)` | **replacing=true → total=模板块数** ✓ |
| applyUserTemplate（用户模板，整页替换） | editor.vue:354 | replacing=true，count=result.blocks.length ✓ |
| handleImportJson（JSON 导入，整页替换） | editor.vue:373 | replacing=true ✓ |

任务点名的疑虑（"替换是清空再插入，应按模板块数而非现有+模板数"）与实现**一致**：`replacing=true` 分支不叠加现有块数。另有双层防护：`parsePageSchema`（validation.ts:174）在保存/入库侧同样按 MAX_BLOCKS 拒绝，且前后端同源 `MAX_BLOCKS` 常量，无漂移可能。
次要备注：`rollbackToVersion`（usePageEditor.ts:698-715）直接 `blocks.value = parsed.blocks`，未过容量预检——回滚目标为服务端已校验过的历史版本，风险极低，登记即可。

---

## T8 文档校准逐项对照

**结论：7 项中 6 项与代码一致；发现 1 个 MEDIUM 配置幻觉问题。**

| 项 | 代码事实 | 文档表述 | 判定 |
|---|---|---|---|
| isSuperAdmin 新表述（admin-api.md/AGENTS.md） | SecurityUtils:91-96 恰两条路径：`ROLE_SUPER_ADMIN` ∨ `ROLE_ADMIN && schoolId==0`；AuthController:365 `schoolId==null→0` 兜底签发 | "两条可达路径……平台级管理员（schoolId 空或 0）命中跨校分支；各校管理员 schoolId≠0 不受影响" | ✓ 准确（"空"发生在签发侧兜底为 0，文档已如此解释） |
| V35 行（DATABASE-MIGRATIONS.md） | V35__ai_chat_session_persistence.sql 两表 + PREPARE/EXECUTE 索引兜底；rollback/U35 存在 | "AI 会话持久化两表、动态、U35" | ✓ 一致 |
| 登记簿 PM-CROSS-01 已修 | ContentController:112-117 `requestType=cross` 分支 + `getCrossContents` | 已修（commit 20ce366） | ✓ |
| 登记簿 PM-AI-P0 已修 | AIChatSessionService 存在；CozeServiceImpl:113 `getRecentMessages(..., HISTORY_CONTEXT_MESSAGES=10)` 组装上下文 | 已修，"最近 10 条历史" | ✓（常量确为 10） |
| 登记簿 PM-RATING-05 已修 | RatingServiceImpl:155 "分数范围0-10" 校验 | 已修，统一 1-10 | ✓ |
| 登记簿 V3-R1-6 登记为"未修/接受风险" | isSuperAdmin 哨兵机制如上；签名不可伪造 schoolId、白名单签发门槛描述准确 | 机制/风险/运维要求描述 | ✓ 与代码一致 |
| .env.example 两个新变量 | `@Value("${feige.admin.user-ids:}")` 默认空（AuthController:68）；`EduSystemProperties.allowInsecure = false`（:55） | `FEIGE_ADMIN_USER_IDS=`（空）、`EDU_SYSTEM_ALLOW_INSECURE=false`，注释含默认值与风险说明 | ✓ 默认值/注释与代码一致；WORKER_ID 移出幽灵清单且 compose:224 确有传递 ✓ |

### ★ MEDIUM 发现（V4-R3-G1）：两个新变量在 Compose/K8s 部署下是"配置幻觉"

`docker-compose.yml` backend 服务 `environment:` 块**未透传** `FEIGE_ADMIN_USER_IDS` 与 `EDU_SYSTEM_ALLOW_INSECURE`（也无 `env_file` 整体注入），`k8s/` 清单中两者均不存在。即：**Compose/K8s 部署里把这两个变量写进 .env 不会产生任何效果**（仅裸跑 JVM 生效）——恰是 .env.example 文件头自我警告的"已配置即生效的安全配置幻觉"。（旁证：同文件先前清单中的 `PAYMENT_CALLBACK_IP_WHITELIST`、`TRUSTED_PROXY_PREFIXES` 同样未进 compose/k8s，属同类既有缺口。）建议：compose backend 增加两条 `FEIGE_ADMIN_USER_IDS: ${FEIGE_ADMIN_USER_IDS:-}` / `EDU_SYSTEM_ALLOW_INSECURE: ${EDU_SYSTEM_ALLOW_INSECURE:-false}`（k8s ConfigMap 同步），或在 .env.example 注释明示"仅裸跑 JVM 生效"。

---

## T9 漂移哨兵补齐（styles-consistency.spec.ts）

**结论：通过。断言非恒真，实跑 12/12 通过。**

- 实测 `vitest run src/styles-consistency.spec.ts`：**12 passed（248ms）**。
- 抽查 4 组新增 compute 断言均为**实锁**而非恒真：
  1. divider/spacer：`borderTop '1px dashed #e8e8e8'` vs `'2rpx dashed #e8e8e8'`、`margin '12px 0'` vs `'24rpx 0'`——两端独立计算对**字面常量**断言，任何一端手写字面量漂移即失败；`assertUnitParity` 同时校验数值 2 倍关系**与单位后缀**（`/px$/`、`/rpx$/`），可拦截"mini 端写了 px"这类单位漂移；非数字值（NaN/'auto'）因数值断言失败被拦截。
  2. notice/searchBar：padding 字面量 '8px 12px'/'16rpx 24rpx'、'8px 16px'/'16rpx 32rpx' + gap/borderRadius parity——实锁。
  3. grid/imageGroup：`gridTemplateColumns === 'repeat(4, 1fr)'` 锁住 props.columns→输出的映射（若 compute 忽略入参返回 repeat(1,...) 即失败）+ gap parity——实锁。
  4. tag/floatButton：tag padding '4px 12px'/'8rpx 24rpx'、border '1px/2rpx solid #4f46e5'、floatButton width/height/bottom/right parity——实锁。
- 弱点（设计内可接受）：颜色/百分比类属性（background、conic-gradient、color）用**跨端相等**断言——两端同向漂移不报；但此类属性本无单位差异，相等即是正确不变量。"never emits NaN"测试额外锁了脏数据健壮性。
- 瑕疵：`void label` 形参未用（装饰性，无碍）。

## 附：同批 diff 的相邻观察（登记不阻版）

- **V4-R3-G2（LOW）**：block-renderers.vue "未知组件" 改为 `t('未知组件')`——共享 i18n locale（zh-CN.json:779 等）的键为英文点分（`unknownComponent`），不存在字面键 "未知组件"，vue-i18n 回退渲染键本身：显示不回归但**翻译并未真正生效**，且 check-frontend-bugs BUG-4 跳过含 `t('` 的行，等于用 no-op t() 包裹使检查器静默（与 page-builder 模块既有的中文串当键惯例一致，属模块级技术债，非本修复独有）。BUG-4 计数修正本身验证通过（分段快照计数，实跑 0 错误 65 提示，exit 0）。
- V4-R3-G3（LOW）：T1.4 注释与实现不符（增强 for 声明实际不可解析）。
- V4-R3-G4（LOW）：T6 removeTemplate/saveAsTemplate 文案无法区分"配额满"与"存储被禁"；模板持久化失败无回归测试。

---

## 统计

核查专项 9/9 完成；门禁/修复验证通过 6 项（T2 规则本体、T3、T4、T5、T7、T9），通过带备注 3 项（T1、T2 豁免、T6、T8）；发现问题 4 条：MEDIUM 1（G1 新 env 变量未透传 compose/k8s=配置幻觉）、LOW 3（G2 no-op t() 使 BUG-4 可静默、G3 脚本注释失真、G4 文案/测试缺口）；实测数据：check-primitive-null 耗时 0.21s、覆盖率 328/432（76%）、盲区 24.1%（web 58.7%/service 10.2%/common 100%）；i18n 140 条删除抽样 10/10 零引用、四语言各 45 key 完全一致；漂移哨兵 12/12 通过；规则 9 全仓 @PublicApi POST 共 10 个（Auth 6 全带 @RateLimit，Payment 4 豁免、其中 virtual/callback 仅验签无 IP 白名单）。
