# W2-X findings 修证（2026-11-09）

> 课题：W2-X-fix-findings；只改 `findings.csv` 的 severity / note / file / line_range，不删行、不改业务代码。
> 修证后新分布：**P0=0 / P1=10 / P2=104 / P3=197 / P4=0**；**A=213 / B=66 / C=32**；数据行 311（原 310 + 补回 1）。
> 修证前分布：P0=1 / P1=9 / P2=103 / P3=195 / P4=2；A=212 / B=66 / C=32。

---

## ① 唯一 P0 按首批 1–3 校口径落定 → P1

**行 ID**：`W3-F-P0-001`（id 字段保留原编号，不重命名；仅 severity 改 P1）

| 字段 | 改前 | 改后 |
|---|---|---|
| severity | P0 | **P1** |
| line_range | `34+72+85` | `34+72+85`（不变） |
| note | 空 | 见下 |

**新 note 原文**：
> 按用户首批 1–3 校口径重定级：1 校=P3（无第二方受损）/ 3 校=P1（A 校误关 B、C 校提现或登录）/ 10 校+=P0（一人错点停 9 校资金）。在 1–3 校口径下定为 P1（跨校资金/停服开关可被单校管理员改写）；若扩到 10 校自动升 P0。已回读核对：V52__forum_settings.sql:8-16 无 tenant_id 列（GLOBAL 单行 PRIMARY KEY id）；JooqForumSettingRepository.java:34 SINGLETON_ID=1L、:47/:72/:85 谓词仅 ID.eq(1) 无 tenant 条件；AdminPermissionCatalog.java:195-201 SCHOOL_ADMIN_KEYS 排除集仅 security.policy/security.ip-whitelist/settings.payment.manage/miniapp.agreements.publish，漏 forum.settings；V2AdminForumSettingsController.java:56 PUT 仅 V2AdminRequests.administrator 粗闸；WalletApplicationService.java:205 if(!withdrawalEnabled.getAsBoolean()) throw CONFLICT 真关闸。行号准确。

**五处证据链回读原文片段**（全部命中）：

1. `V52__forum_settings.sql:8-16`
   ```sql
   CREATE TABLE forum_setting (
       id            BIGINT       NOT NULL,
       settings_json JSON         NOT NULL,
       version       BIGINT       NOT NULL,
       reason        VARCHAR(200) NULL,
       updated_by    VARCHAR(64)  NULL,
       updated_at    DATETIME(6)  NOT NULL,
       PRIMARY KEY (id)
   ) ENGINE = InnoDB COMMENT 'GLOBAL 论坛运行设置（单行，settings_json 覆盖注册表默认）';
   ```
   无 tenant_id 列；注释 :6-7 明写"v1 是全局单行（GLOBAL）：所有租户共享一份阈值"。

2. `JooqForumSettingRepository.java:34`
   ```java
   private static final long SINGLETON_ID = 1L;
   ```
   `load()` :47 `where(ID.eq(SINGLETON_ID))`；`casUpdate()` :72 `where(ID.eq(SINGLETON_ID))`、:85 `insertInto(...)` 全部仅谓词 `ID.eq(1L)`，无 tenant 条件。

3. `AdminPermissionCatalog.java:195-201`
   ```java
   private static final Set<String> SCHOOL_ADMIN_KEYS = INDEX.keySet().stream()
           .filter(key -> !Set.of("security.policy", "security.ip-whitelist",
                   "settings.payment.manage",
                   "miniapp.agreements.publish").contains(key))
           .collect(Collectors.toUnmodifiableSet());
   ```
   排除集 4 键，无 `forum.settings`。

4. `V2AdminForumSettingsController.java:56`（PUT 方法体内）
   ```java
   var admin = V2AdminRequests.administrator(request);
   ```
   仅粗闸"是否管理员"，无细粒度 `forum.settings` 权限校验。

5. `WalletApplicationService.java:205`
   ```java
   if (!withdrawalEnabled.getAsBoolean()) {
       throw ErrorCode.CONFLICT.of("提现功能当前关闭，请稍后再试");
   }
   ```
   `money.withdrawalEnabled` 真关闸，关闭时冻结分录/结算单/幂等占有全部不发生。

---

## ② P4 归一 → P3（2 条）

| ID | 改前 severity | 改后 severity | 追加 note |
|---|---|---|---|
| `GAP2-b29-F13`（zh-CN/admin.json:1 key 顺序与 zh-TW 不同） | P4 | **P3** | 原自报 P4，按 schema 归一到 P3（schema 仅定义 P0–P3 四档）。 |
| `GAP2-b29-F14`（zh-TW/admin.json:1 清单声明 5561 行实际 5654 行） | P4 | **P3** | 原自报 P4，按 schema 归一到 P3（schema 仅定义 P0–P3 四档）。 |

---

## ③ 误判去重回滚：补回 GAP2-b3-P2-001

**回代码确认结论**：`V2AdminRoleController.java` 内两个不同代码点，上一轮被误去重，本轮补回为独立行。

| 对比项 | W3-A-001（保留） | GAP2-b3-P2-001（本次补回） |
|---|---|---|
| line_range | `98-185` | `169-188` |
| 关切 | 方法体缺 `administrator()` 粗闸 | 路径/请求体 `PublicId.parse` 无 `isValid` 前置 |
| 代码证据 | 类 javadoc :31-33 明写"授权不在方法体——全部端点由 AdminPermissionInterceptor 按注册表强制"；方法体只调 `V2Requests.tenant(request)` | :169 `permissions.assignmentOf(actor, PublicId.parse(accountId))`；:178 `PublicId.parse(roleId)`；:186/:188 `PublicId.parse(body.roleId())` / `PublicId.parse(accountId)` |
| 缺陷性质 | 授权粗闸是否冗余（设计取舍） | 输入形状校验缺失 → 畸形 UUID 抛 IAE 可能落 500 |
| severity | P2 | P2 |

**补回行完整字段**（追加在 csv 末行）：
- id=`GAP2-b3-P2-001` / slice=`GAP2-b3` / module=`后台-角色` / severity=`P2` / disposition=`A`
- file=`server-v2/feige-web/src/main/java/com/feige/v2/web/rest/admin/V2AdminRoleController.java` / line_range=`169-188`
- 标题：V2AdminRoleController 路径/请求体 roleId/accountId 直接 PublicId.parse，畸形 UUID 可能 500 而非 400
- 关键证据：`PublicId.java:98-103` `public static PublicId parse(String text) { if (text == null || !isValid(text)) { throw new IllegalArgumentException("非法 PublicId: " + text); } ... }`

---

## ④ 9 条 P1 + 1 条 P0（改级后 P1）逐条回读核对

| ID | 原 file:line | 回读结论 | 处置 |
|---|---|---|---|
| W2-G-P1-001 | `RefundApplicationService.java:116-120` | 行号准确。:116-120 为 `refundableByOwner`，返回 `payee.type()==USER_WALLET && ownerId.equals(order.userId())`，VIP_LIABILITY 池化被拒。 | note 追加"已回读核对…行号准确" |
| W2-G-P1-002 | `AdminStateVocabulary.java:221` | **行号错位**。:221 实为 `SECONDHAND_LISTING_TRADE_MODE`；`ORDER_BIZ_TYPE = List.of("SECONDHAND","ERRAND")` 在 :225。 | line_range **221 → 225**；note 写明修正 |
| W2-E-P1-001 | `errand-order/index.vue:759` | 行号准确。:759 `squareMode = computed(() => view.value==='list' && activeTab.value==='OPEN')` 即抢单广场。 | note 追加"已回读核对…行号准确" |
| W2-E-P1-002 | `errand-publish/index.vue:118-121` | 行号准确。:118 fee 输入框、:119 feeHint、:120 suggestedFeeText、:121 suggestedEtaText，无分项计价。 | note 追加"已回读核对…行号准确" |
| W2-E-P1-003 | `errand-order/index.vue:1556-1561` | **行号完全错位**。:1556-1561 为 `handleReceiptCode` 收货码提交（`RECEIPT_CODE_PATTERN.test(code)`），与取消费无关。取消按钮在 :150-154（`publisherCanCancel(item)` / `@tap="handleCancel(item)"`），`handleCancel` 弹窗在 :1610-1614（仅文案"the-reward-will-be-refunded-per-platform-rules"，无取消费分项/预估）。 | line_range **1556-1561 → 150-154;1610-1614**；note 写明修正 |
| W1-09-GAP-1 | `server-v2/feige-bootstrap/src/test`（目录）/ line_range=`无 VIP 用户端 E2E` | 测试缺口类 finding，file 为目录、line_range 为描述性文字，无具体代码行可回读；证据 `ContractsValueTest.java:20` 已回读 = `assertThat(PaymentBizType.valueOf("VIP")).isEqualTo(PaymentBizType.VIP);` 准确。 | note 写明"测试缺口类…证据 :20 已确认" |
| W1-12-P1-001 | `V115__drop_user_credit_and_review_positive.sql:28` | 行号准确。:28 `DROP TABLE IF EXISTS user_credit;`；注释 :9 声明 U115 回滚建表。 | note 追加"已回读核对…行号准确" |
| W1-13-money | `openapi.yaml:18291-18293` | 行号准确。:18291 `fee: { type: number, format: decimal, ... }`、:18293 `price: { type: number, format: decimal, ... }`，未走 MoneyMinor 整数分。 | note 追加"已回读核对…行号准确" |
| GAP2-b26-P1-001 | `zh-CN.json:1361` | 行号准确。:1361 `"UPHeld": "申诉成立"`，同层 NONE/OPEN/REMOVED 均全大写。 | note 追加"已回读核对…行号准确" |
| W3-F-P0-001（改级） | `JooqForumSettingRepository.java:34+72+85` | 行号准确；五处证据链全部命中（见 ①）。 | severity P0→P1；note 重写为三档口径 + 证据链 |

**行号准确率小结**：10 条中 8 条行号准确、2 条行号错位（W2-G-P1-002 偏移 4 行；W2-E-P1-003 完全错位到无关函数）。与 QA 抽检 70% 准确率的预期吻合，已全部修正。

---

## ⑤ 回读校验（PowerShell）

```
数据行数: 311
列数: 13
列名: id,slice,module,severity,disposition,file,line_range,title,problem,impact,recommendation,evidence,note
severity: P1=10 / P2=104 / P3=197（P0=0 / P4=0）
disposition: A=213 / B=66 / C=32
```

CSV 分隔符未被破坏（Import-Csv 正常解析 311 行 × 13 列），新增行追加在末位，未删除任何原行。
