# V11 并行会话在途改动提交前复审（v11-r1-backend）

> 复审对象：`git status --short -- server/` + `git diff HEAD -- server/`（复审窗口内 HEAD 由 23fc682 → d374f13，作者并行提交持续进行；本报告所有 HEAD 引用以 **d374f13** 为准，行号以复审时点工作树为准）。
> 基线对照：`audit-findings/v9-parallel.md`。v9 之后已入库的提交：ef17209（v9 报告）、dca767c、fcd39e7、c00cfbb、1e5bcce、23fc682、d374f13（对应 V47 collect_folders / V48 creditScore / V49 isOfficial 已跟踪）。
> 门禁实测：`check-migration-consistency.mjs` ✅（工作树 49 个迁移、latest V49）——注意该门禁只看工作树，发现不了 V11-N1 的"提交乱序"问题。
> 日期：2026-09-16。只读复审，未修改任何源码文件（未执行编译/测试写 target，静态证据已足）。

---

## 专项一：提交完整性（本批最大风险面）

### V11-N1 [P1] V43~V46 及 U43~U46 至今未跟踪，而 V47~V49 已提交——Flyway 乱序静默跳过 + HEAD 实体/DDL 脱节
- 文件：`server/feige-web/src/main/resources/db/migration/V43__secondhand_want_relation.sql`、`V44__feedback_workflow.sql`、`V45__secondhand_offer_idempotency.sql`、`V46__user_locale_preference.sql`、`rollback/U43~U46`（全部 `??` 未跟踪）；对照已跟踪的 `V47__collect_folders.sql`、`V48__user_credit_score.sql`、`V49__user_official_flag.sql`。
- 问题（三连）：
  1. **实体已先行入库**：HEAD `User.java:119-120` 已带 `@TableField("locale")`，而建列的 V46 未跟踪——任何从提交 checkout 构建的产物（CI/staging）跑 Flyway 后 `bbs_user.locale` 不存在，locale 写链路一旦随代码入库即 `Unknown column` 500（当前 HEAD 恰好 UserController 的 updateLocale 还在工作树，属于"还没炸"的潜伏态；`offerState`/`SecondhandWant`/`Feedback` 因实体也在工作树而暂未脱节）；
  2. **乱序风险**：若某环境（staging/同事库）先应用了 V47~V49，之后 V43~V46 才提交，Flyway 默认 `outOfOrder=false` 会**静默忽略**这四个低版本迁移（仅 warn 日志），`bbs_secondhand_want`/`bbs_feedback`/`offerState`/`locale` 永远缺列，且 `check-migration-consistency.mjs` 无法发现（它只验证工作树内版本连续）；
  3. 回滚配套 U43~U46 同样未跟踪，发布手册引用会 404。
- 建议（给并行作者，提交前执行）：**本批必须把 V43~V46 + U43~U46 与其余代码放进同一提交一次性入库**（版本号无需改——只要四个迁移与 V47~V49 在同一个首见快照中，"新库按序全应用"即成立）；若确有环境已单独应用 V47+，对该环境手工补执行四条 SQL 或临时 `spring.flyway.out-of-order=true` 并在 RELEASE-AND-ROLLBACK.md 登记。

### V11-N2 [P1] 在途改动被拆分提交：HEAD（d374f13 / 23fc682）自身不可编译、已提交的测试在 HEAD 必红
- 证据（均对 HEAD 取证）：
  1. `ChatServiceImpl:142-143` 已带 `@Override getUnreadCount`，但 HEAD 的 `ChatService` 接口**无此声明**（声明在工作树 `ChatService.java` 的 +3 行）→ javac 失败；
  2. `CommentServiceImpl:230` 已带 `@Override pageMainComments(…, String userId)`（HEAD 接口无 5 参重载）、`CommentServiceImpl:246/249` 调 `comment.setLiked(…)` 而 HEAD `Comment` 实体**无 `liked` 字段** → javac 失败（配套的接口 default 与实体字段都在工作树）；
  3. HEAD `RatingServiceUnitTest:73` `new RatingServiceImpl(ratingObjectMapper, userRatingService, ratingLikeMapper, stringRedisTemplate)` 4 参构造，而 HEAD `RatingServiceImpl` **无 `stringRedisTemplate` 字段**（工作树补）→ 已提交的 `LikeGuardTests`（含 `guardKey_andTtl_matchConvention` 等 3 个用例）在 HEAD 编译失败；且 **c00cfbb 提交信息宣称"ratinglike SETNX守卫"已修，守卫实现实际至今只在工作树**——changelog 与事实不符。
- 影响：对 HEAD 跑 CI / bisect / 回滚验证全红；"已修"登记失真。
- 建议：把"接口声明 / 实体字段 / 构造参数 / 测试"与实现视为一个原子单元提交；下一个提交信息中注明 d374f13/23fc682/c00cfbb 的红态由本批收口。

### V11-N3 [P1] CommentServiceCoverage2Test 仍挂：getChildComments 新增 getById 回溯后 spy 的 baseMapper 为 null（评论域重构未收尾）
- 文件：`server/feige-service/src/test/java/com/feige/service/CommentServiceCoverage2Test.java:154-165`（`pageMainComments_andChild`）
- 链路：23fc682 给 `CommentServiceImpl.getChildComments`（现 :273-285）加了 `Comment parent = getById(commentId)`（匿名帖回溯，P2-2）。该测试只 stub 了 `service.list(any(Wrapper))`；`MybatisPlusTestBase` 只初始化 TableInfo lambda 缓存、**不注入 baseMapper**，spy 走真 `getById` → `getBaseMapper()` 抛 `IllegalStateException("baseMapper can not be null")`。工作树测试 diff（+setOps mock、+liked 新用例）**没有修这个挂点**。
- 建议（一行可修）：在 `pageMainComments_andChild` 中补 `doReturn(null).when(service).getById("rc1");`（或 stub 一个非匿名 Content 并对 `contentService.getById` 打桩），getChildComments 断言即可通过。
- 重构完成度评估：实体/接口/控制器三层在工作树已自洽（`liked` 为 `@TableField(exist=false)` 不落库、controller 按 userId 有无选 5 参/3 参、Redis 读失败降级 false、key `feige:comment:like:` 与写路径一致）；缺口即本条测试挂点 + V11-N2 的 HEAD 红态。新增 `pageMainComments_populatesViewerLikeState`（:68-81）断言真实（true/false 双分支）。

---

## 专项二：乱码（V9-12 跟踪）

### V11-N4 [P1] V9-12 GBK 乱码**未修且扩散**：用户可见消息依旧，新增测试再添 3 处
- 未修（v9 原位逐一复核，现工作树仍在）：
  - `server/feige-web/src/main/java/com/feige/web/controller/PlateController.java:98` —— `@Operation(summary = "鑾峰彇褰撳墠鐢ㄦ埛宸插姞鍏ョ殑鏉垮潡")`（OpenAPI 脏数据）；
  - `PlateController.java:104` —— `BusinessException(…, UNAUTHORIZED, "璇峰厛鐧诲綍")`：**用户可见**（mini user-home 圈子 tab 未登录/token 过期直接 toast 乱码），应为"请先登录"；
  - `server/feige-service/src/main/java/com/feige/service/domain/content/service/PlateService.java:22` —— javadoc 乱码（含截断字节 `銆?`，注释内不影响编译）；
  - `PlateServiceUnitTest.java:398-425` —— getMyPlates 嵌套类 `@DisplayName`×2 + 夹具名 `"鏍″洯鐢熸椿"`/`"宸插叧闂澘鍧?"` 乱码（即 v9 所指 399-421 区域原样）。
- **新增扩散**：`server/feige-web/src/test/java/com/feige/web/controller/PlateControllerTest.java:135、150` —— 两个新 `@DisplayName` 乱码（v9 清单外的第 4 个文件，同一功能 my-plates）。
- 建议：提交前 7 处统一改正确中文；乱码连续两轮集中于 plate/my-plates 相关编辑动作，请作者检查编辑器对这几个文件的保存编码（建议顺手加 mojibake 哨兵 grep 进 security-gate）。

---

## 专项三：v9 P2 项复核（新增量对照）

### V11-N5 [P2] V9-3 未修：offerState CAS 仍只改卖家副本，买家副本永远 pending
- 文件：`server/feige-service/src/main/java/com/feige/service/domain/trade/service/impl/SecondHandChatServiceImpl.java:221-236`（工作树）
- 现状：claim CAS 仅 `eq(id, chatId)` + `eq(receiverId, sellerId)` 命中卖家副本；之后 :249-252 仍走 sendMessage 双副本文本通知。v9 建议的对称 UPDATE 未采纳，也未按 v9 备选方案在 V45 补充节如实声明"幂等态仅落卖家副本"。持久化已接受态对买家的核心场景（换设备/通知刷出 200 条窗口）仍未生效。
- 建议：按 v9-3 给出的 8 行对称 UPDATE（senderId/receiverId/messageType/messageContent 四等匹配 + pending→accepted）在主 claim 后同事务补上；或撤回 `offer.utils.ts` "pre-V45 rows" 注释并在文档明示。

### V11-N6 [P2] V9-4 未修：FeedbackServiceImpl.reply 对 null status 仍 NPE（500 而非 400）
- 文件：`server/feige-service/src/main/java/com/feige/service/domain/operation/service/impl/FeedbackServiceImpl.java:96`（未跟踪新文件）
- 现文：`if (!StringUtils.hasText(id) || !STATUSES.contains(status))` —— `Set.of(...).contains(null)` 抛 NPE；`PUT /v1/feedback/admin/{id}` 传 `{"reply":"x"}` 缺 status 时 500。
- 建议：加 `status == null` 守卫 + `ReplyDTO.status` 补 `@NotBlank`（DTO 校验是本批 ValidationConfig/i18n 的同主题，顺手闭环）。
- 附带状态：V9-5（状态机任意互转）也未修——`reply()` :95-118 无 closed 迁出守卫，维持 P3 原判；V9-6（mini feedback 页 :129 过时注释"后端暂无 /v1/feedback 路由"）同样未修，FeedbackController 已在工作树，注释与事实相反。

### V11-N7 [P2] V9-7 未修：locale 仍只写不读（附 V9-8 亦未修）
- 写链路在（工作树 `UserController.java:85-97` updateLocale + :50 白名单），但全库无任何 `User.getLocale()` 下发读点（grep 仅命 MessageUtils/ValidationConfig 的 `LocaleContextHolder`，与列无关）；mini 无切换入口。V46 注释/文档"换设备恢复"仍超前于实现。V9-8 的 `admin.menu.feedback` 四语言包 key 也仍未补（`packages/i18n/src/locales/*/admin.json` 均无）。
- 建议：维持 v9 的二选一（补读链路 ~20 行 / 文档降级 + KNOWN-ISSUES 登记），别让两个"文档宣称已支持"的条目带着失真状态入库。

### V11-N8 [P2] DATABASE-MIGRATIONS.md 版本范围陈述已过时（V1~V46 → 实际 V1~V49），V9-1 三处事实错误原样未动
- 文件：`docs/operations/DATABASE-MIGRATIONS.md:3、25、130、142` —— 今天 V47/V48/V49 已提交入库，文档头/§2 清单/§7/§13 仍写"V1 ~ V46"；:75-76 的 V45/V46 行依旧"`bbs_secondhand_chat` + `offer_state` + **静态**"三重错误（实际 `bbs_second_hand_chat` + camelCase `offerState` + 动态守卫，§8 :190 的表述才是对的）。
- 建议：清单行扩到 V49；V45 行照抄 §8 表述；顺带把 V47/V48/V49 三行按"实体列名 camelCase/动态守卫"口径补齐（V48 的 `creditScore`、V49 的 `isOfficial` 同为 information_schema 守卫式，勿标静态）。

---

## 专项四：新增逻辑通读（新增端点/实体列/事务/租户）

### V11-N9 [P3] RatingServiceImpl SETNX 守卫：STATUS_UNKNOWN 回滚不释放键（30 天误拒窗口）+ 赞/踩互斥并发时错误文案张冠李戴
- 文件：`server/feige-service/src/main/java/com/feige/service/domain/rating/service/impl/RatingServiceImpl.java:415-435`（registerGuardReleaseOnRollback 仅 `STATUS_ROLLED_BACK` 删键）
- 问题：
  1. 事务状态 UNKNOWN（进程崩溃等）时键留存 30 天；若事务实际回滚（DB 无行），该用户对该评价的 like/dislike 走不到 existing 分支、SETNX 永远失败 → 误拒至 TTL。窗口极窄、可接受，但一行可收敛；
  2. 并发一赞一踩时，后来者收到的文案与其实际操作相反（想踩收到"已点踩过"，实际是对方赞在途）——纯文案噪音。
- 建议：UNKNOWN 分支也删键（宁可多放行，existing 查询兜底）；文案合并为"操作频繁，请稍后重试"。根治仍以 dim-consistency D-1 唯一索引为准（已登记，注释闭环清晰）。守卫主体设计（提交后留键、在途互斥、Redis 异常降级放行、不误删他人键）正确，`RatingServiceUnitTest.LikeGuardTests`（键格式/TTL/双分支）断言真实——**但注意该测试与实现的配套关系被 V11-N2 拆断**。

### V11-N10 [P3] "default 兼容重载静默丢参"模式在三个接口重复出现，无编译期防漏信号
- 文件：`CommentService.java`（5 参 default 丢 userId）、`OperationManagementService.java`（adminPageAdv 5 参 default 丢 showPosition；getOperationRecords 5 参 default 丢 operator/action）
- 现状：唯一实现均 @Override 全参版本，行为正确；但该 shim 一旦出现第二实现（或实现漏写 @Override，靠 default 编译通过），过滤条件静默失效且无任何告警。
- 建议：default 体内抛 `UnsupportedOperationException("must override")`（确认无外部实现依赖默认行为），或团队约定此类 compat shim 必须配 @Override 存在性检查。

### V11-N11 [P3] PlateController 错误消息风格不一致（英文 + 乱码混排）
- 文件：`server/feige-web/src/main/java/com/feige/web/controller/PlateController.java:82-84、104`
- `getPlateInfo` 抛 `NOT_FOUND, "plate not found"`（英文），同文件 :104 是乱码中文，全项目其余 BusinessException 均规范中文。纯一致性/可读性问题，随 V11-N4 一并修。
- 建议：统一中文（"板块不存在"/"请先登录"），或统一走 MessageUtils 错误码文案。

- 正确项（新增量逐项，一行带过）：`TotpUtils` 静态 `SECURE_RANDOM` 复用（`nextBytes` 线程安全）正确；`WalletServiceImpl` 转账补偿 rider/riderId null 守卫（防补偿路径 NPE 吞掉真实失败日志）正确；`OssController.readFileHeader` 循环读满 12 字节（短读不再误拒）+ `startsWith/startsWithAt` 越界守卫完整（`length < offset+magic.length` 先行返回），空文件走 FILE_TYPE_NOT_ALLOWED 而非 500，`OssControllerTest` 2 字节分段流用例真实复现；`RemindWebSocketHandler` markRead 先落库（`RemindService.markAsRead(remindId,userId)` 签名核实存在、构造注入、两个测试同步更新、外层 catch 兜底不炸连接）正确；`CommonApiController` unread-count 聚合（remind+chat+secondhand 计入 total，`offlinePending` 仅诊断不计入防双计，@RateLimit 30/60s，未登录显式 UNAUTHORIZED；`WebSocketSessionRegistry.getUnreadCount`/`SecondHandChatService.getUnreadCount` 均真实存在）正确；`ContentController` V10-1 缓存投毒修复正确——键只含 (requestType,schoolId,pageSize) 故仅"默认首页形态"（plateId 空 + contentType==-1，与 defaultValue 对齐核实）读写缓存，带维度请求直查 DB；`CACHE_MAPPER` 静态单例 + findAndRegisterModules 修 LocalDateTime 序列化（原读写各自 new JsonMapper 必抛且被吞，60s 缓存从未生效——修复让缓存第一次真正可用，负缓存 15s→30s 一致性无风险）；`ErrandController` applicantQualification 并入三方视角置空 + maskContact ≤3 位全掩（4~8 位首尾式既有行为保留）正确；`PartyCreateDTO` @Size 与列宽对齐（address 255→200 对齐 VARCHAR(200) 防 strict 1406 兜底 500；lat/lng/sexType/payType 20；images TEXT 显式注释不限长）正确，`DtoValidationCoverageTest` 201/200 边界 + lat 21 断言真实；`OperationManagementServiceImpl` operator 精确 eq + action LIKE(changeInfo/note) 服务端分页前过滤、旧 3 参重载无 @GetMapping 不暴露端点、`adminPageAdv` showPosition 断言 `show_position` 与 `Advertisement.@TableField("show_position")` 一致——测试断言真实；`MybatisPlusConfig` 增两行忽略清单核实：`bbs_secondhand_want` 无 school_id 列（V43 DDL 复核）正确必忽略，`bbs_feedback` 有 school_id 但忽略是合理选择（防租户拦截器给 INSERT 强插/给 super-admin 跨校 SELECT 强拼，归属由 service 层 submit 写 JWT schoolId + listAdmin/reply 显式 eq 保证，与 bbs_announcement 先例同型），`MybatisPlusConfigCoverageTest` +2 断言真实；`UserSchoolServiceImpl` safePage/safePageSize（含 0/1000 夹紧用例）正确；`ContentRecommendationService` `& Integer.MAX_VALUE` 掩符号位修 `Integer.MIN_VALUE` 边界正确；V45/V46 `information_schema` 守卫 + PREPARE/EXECUTE 写法正确可重复执行，U43~U46 与 V 一一对应；V43 唯一键 `uk_secondhand_want_user_item` 建表自带（V9-2 的存量表兜底仍未做，维持可选项原判）；`SecondhandServiceImpl.wantItem` 查-插-捕 DuplicateKeyException 幂等 + 本人商品/非在售拒绝，`SecondhandServiceP0EnhancementTest` selectOne 序列驱动断言真实；`V42EntityTableBaselineTest` offerState 跳过分支 + V45 `ADD COLUMN` 断言真实；`ValidationConfig`（新文件）LocaleContextHolder 插值包装器实现正确（底座保留 ResourceBundleMessageInterpolator、显式 locale 重载透传、Bean 名 defaultValidator 让位 Boot 自动配置，Hibernate 8 消息缓存键含 locale 不串语言）；`UserServiceWechatApiCoverageTest` 的 js_code 掩码用例（ListAppender 断言不含明文、含 codeLen/codePrefix）与已提交的 `UserServiceImpl:480` 实现匹配——**wxCode2session 日志掩码已落地（已提交），其测试尚在工作树待随批提交**。

---

## v9 项状态标注

| v9 项 | 级别 | 状态 |
|---|---|---|
| V9-1 迁移文档 V45/V46 三处事实错误 | P2 | **未修**（且版本范围陈述新增过时，见 V11-N8） |
| V9-2 V43 无唯一键存量兜底 | P3 | 未修（v9 已标可选，维持） |
| V9-3 offerState 只改卖家副本 | P2 | **未修**（见 V11-N5） |
| V9-4 reply null status NPE | P2 | **未修**（见 V11-N6） |
| V9-5 反馈状态机无约束 | P3 | 未修（复核 :95-118 无 closed 守卫） |
| V9-6 mini 反馈页过时注释 | P3 | 未修（:129 原文仍在） |
| V9-7 locale 只写不读 | P2 | **未修**（见 V11-N7） |
| V9-8 admin.menu.feedback 裸 key | P2 | 未修（四语言包仍无） |
| V9-9/V9-9b usePageTemplates 内存态 | P2 | 本会话范围外（前端），未复核 |
| V9-10 CI 收紧无基线 | P2 | 本会话范围外（CI），未复核 |
| V9-11 useEditorHistory 快照 | P3 | 本会话范围外（前端），未复核 |
| V9-12 三处 GBK 乱码 | P1 | **未修且扩散**（见 V11-N4，7 处待修） |
| V9-13 工作树杂物 | P3 | 本会话范围外，未复核 |

（v9 后端项 8 个中：仅 V9-2 属"可选未修"；其余 7 个全部原样——本批增量集中在 V47~V49 新功能，v9 待办没有随批收敛，建议作者把 v9 报告的"必须处理"四项与本批 V11-N1/N2 一起列入同一收口提交。）

---

## 统计

| 级别 | 数量 | 编号 |
|---|---|---|
| P0 | 0 | — |
| P1 | 4 | V11-N1（V43~V46 未入库 × V47~V49 已提交：乱序跳过 + 实体/DDL 脱节）、V11-N2（拆分提交致 HEAD 不可编译/已提交测试必红，含 c00cfbb changelog 失真）、V11-N3（CommentServiceCoverage2Test baseMapper 挂点未修）、V11-N4（V9-12 乱码未修且扩散至 7 处，含用户可见消息） |
| P2 | 4 | V11-N5（V9-3 买家副本）、V11-N6（V9-4 NPE）、V11-N7（V9-7/V9-8 只写不读 + 裸 key）、V11-N8（迁移文档范围过时 + V9-1 原样） |
| P3 | 3 | V11-N9（SETNX UNKNOWN 键 + 文案）、V11-N10（default 丢参 shim 模式）、V11-N11（错误消息风格混排） |
| 正确项确认 | 20+ | 见专项四逐项（含 8 个配套测试用例真实性抽查：liked 回填、wantItem 幂等、offer 幂等、showPosition 过滤、负缓存、夹紧、掩码、分段读——断言均真实） |

**总结论**：本批新增业务逻辑（V10-1 缓存投毒修复、unread-count 聚合、rating SETNX 守卫、上传头读加固、Errand 脱敏扩展、DTO 列宽对齐、ValidationConfig i18n）方向与实现质量均高，测试断言抽查无虚设。但**提交工程问题是本批最大风险**：迁移文件与代码被拆在"未跟踪工作树 vs 已提交 HEAD"两侧，已造成 HEAD 三处不可编译点、一处实体/DDL 脱节和一处 changelog 失真；v9 的后端待办（乱码/NPE/文档错误）全部原样未动。提交前**必须**收口：V11-N1（V43~V46+U43~U46 随批入库）、V11-N2（接口/实体/构造参数与实现原子提交）、V11-N3（一行 stub 修复测试）、V11-N4（7 处乱码）；强烈建议同批带走 V11-N5~N8。
