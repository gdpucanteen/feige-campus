package com.feige.v2.web.rest.admin;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.feige.v2.platform.port.OperationAuditGateway;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 值域的第二道闸：{@link AdminStateVocabulary} 必须与<b>契约里的枚举</b>逐字、逐序相等，
 * 而且管理端那几个行 schema 的 {@code state} 字段必须真的指向这些枚举。
 *
 * <p>为什么在 Java 侧读 YAML 而不是让门禁脚本静态解析 Java：左边这一半有几条是<b>算出来的</b>
 * （{@code names(ContentStatus.values())}、两台订单状态机的并集），脚本读不出值；
 * 而枚举/反射在测试进程里就是现成的值。契约 ⇄ 前端那一半由
 * {@code scripts/v2/check-contract-sync.mjs} 的 F 段守着。三段接成一条链：
 * 领域常量 → 服务端值域 → 契约枚举 → 页面下拉，每一段都有一处会失败的核对。
 *
 * <p>读不到文件、解析不到枚举块都<b>直接失败</b>：一个"读不到就当通过"的契约核对比没核对更坏，
 * 它会在台账里留下一条绿灯。
 */
class AdminStateContractVocabularyTest {

    /** subject → 契约里那枚枚举名（顺序固定，便于失败信息可读）。 */
    private static final Map<String, String> ENUM_FOR_SUBJECT = ordered(
            "content", "AdminContentState",
            "announcement", "AdminAnnouncementState",
            "page", "AdminPageState",
            "activity", "AdminActivityState",
            "rating", "AdminRatingState",
            "feedback", "AdminFeedbackState",
            "order", "AdminOrderState",
            "secondhand_listing", "AdminSecondhandListingState",
            "riders", "AdminRiderState",
            // V129 审批中心：state 筛选与行 schema 共用 AdminApprovalState
            "approval", "AdminApprovalState",
            // V135 积分商城：目录上下架与兑换状态机，筛选侧与响应行同一枚枚举
            "reward", "AdminRewardState",
            "rewardRedemption", "AdminRewardRedemptionState");

    /** 管理端行视图 schema → 它的 state 该指向哪枚枚举（筛选侧与响应侧不许两套词汇）。 */
    private static final Map<String, String> ENUM_FOR_RECORD = ordered(
            "AdminContentRecord", "AdminContentState",
            "Announcement", "AdminAnnouncementState",
            "PageTemplate", "AdminPageState",
            "Activity", "AdminActivityState",
            "Rating", "AdminRatingState",
            "Feedback", "AdminFeedbackState",
            "AdminOrderRecord", "AdminOrderState",
            "Board", "AdminBoardState",
            // V135 积分商城：目录行与兑换行的状态格各自指向本行的枚举（筛选与响应不许两套词汇）
            "AdminRewardEntry", "AdminRewardState",
            "AdminRewardRedemptionEntry", "AdminRewardRedemptionState");

    /**
     * 审计日志那条不参与 subject 登记表对账：它的 {@code state} 是门禁结论，由 Spring 直接绑
     * 端口枚举 {@code OperationAuditGateway.StateFilter}（上一条用例钉那条），不是"某一列可按值筛"。
     */
    private static final String AUDIT_STATE_ROUTE = "/api/v2/admin/audit-logs";

    /**
     * 提现队列那条不参与 subject 登记表对账：{@code /admin/withdrawals} 的 state 筛由
     * 提现裁决台自有口径（{@code WITHDRAWAL_STATE_DOMAIN} → 专用闸）覆盖，不经通用
     * {@code AdminReadGateway}/BY_SUBJECT，也不在 {@code AdminStateVocabulary} 登记。
     * （{@code /admin/errand/riders} 曾与本线一并豁免；合入 main 后 riders 已按
     * 77d7320e 的口径进登记表且契约路由同在，豁免反而制造"登记失联"，故移除。）
     */
    private static final java.util.Set<String> TYPED_ERRAND_STATE_ROUTES =
            java.util.Set.of("/api/v2/admin/withdrawals",
                    // 补偿工单的 state 由仓储按域枚举直接筛（CompensationCase.State），
                    // 不经 AdminReadGateway/BY_SUBJECT，也不进 AdminStateVocabulary 登记表。
                    "/api/v2/admin/funds/compensation-cases",
                    // 2026-11-27 仲裁工作台的页签：state 是仲裁案件态（ArbitrationCase.State，
                    // 待裁决/待执行/已执行），由控制器在应用层按聚合里的案件态筛，
                    // 读端口只按"有没有仲裁行"取订单，同样不经通用读网关的 subject 词表。
                    "/api/v2/admin/secondhand/disputes",
                    // 历史匿名策略审批直接按领域 State 解析并交给专用服务分页，
                    // 不经通用读网关；筛选、领域和响应值域由下方专项用例精确对账。
                    "/api/v2/admin/secondhand/legacy-anonymous-policy-approvals");

    @Test
    @DisplayName("服务端值域 = 契约枚举：逐字且逐序（顺序就是下拉的显示顺序）")
    void vocabularyMatchesContractEnums() throws IOException {
        Map<String, List<String>> enums = enumBlocks(readContract());
        for (Map.Entry<String, String> entry : ENUM_FOR_SUBJECT.entrySet()) {
            List<String> declared = enums.get(entry.getValue());
            assertThat(declared).as("契约里没有 %s —— 枚举块没被解析到（判据本身要能失败）", entry.getValue())
                    .isNotNull();
            assertThat(AdminStateVocabulary.domainOf(entry.getKey()))
                    .as("%s 的服务端值域与契约 %s 不一致", entry.getKey(), entry.getValue())
                    .containsExactlyElementsOf(declared);
        }
    }

    @Test
    @DisplayName("管理端每个行 schema 的 state 字段都 $ref 到那一列自己的枚举")
    void adminRecordsPointAtTheirOwnEnums() throws IOException {
        String yaml = readContract();
        for (Map.Entry<String, String> entry : ENUM_FOR_RECORD.entrySet()) {
            assertThat(stateRefOf(yaml, entry.getKey()))
                    .as("%s.state 的取值域", entry.getKey())
                    .isEqualTo("#/components/schemas/" + entry.getValue());
        }
    }

    @Test
    void secondhandCompletionGroupsUseTheRegisteredContractVocabularies() throws IOException {
        String yaml = readContract();
        Map<String, List<String>> enums = enumBlocks(yaml);
        String schema = "AdminSecondhandCompletionGroup";
        assertThat(refOf(yaml, schema, "deliveryMode"))
                .isEqualTo("#/components/schemas/AdminSecondhandCompletionDeliveryMode");
        assertThat(refOf(yaml, schema, "paymentChannel"))
                .isEqualTo("#/components/schemas/AdminSecondhandCompletionPaymentChannel");
        assertThat(AdminStateVocabulary.SECONDHAND_COMPLETION_DELIVERY_MODE)
                .containsExactlyElementsOf(enums.get("AdminSecondhandCompletionDeliveryMode"));
        assertThat(AdminStateVocabulary.SECONDHAND_COMPLETION_PAYMENT_CHANNEL)
                .containsExactlyElementsOf(enums.get("AdminSecondhandCompletionPaymentChannel"));
    }

    @Test
    @DisplayName("公开读路径那枚有损枚举没有被管理端复用；board 的推导态可显示不可筛")
    void publicVocabularyStaysPublic() throws IOException {
        Map<String, List<String>> enums = enumBlocks(readContract());
        // ContentState 仍然服务公开 Content/Comment（那是折叠过的五值词汇，不归本切片管）
        assertThat(enums.get("ContentState"))
                .as("公开读路径的折叠词汇还在，但管理端一条都不许指过去")
                .contains("PENDING_REVIEW", "FOLDED", "REMOVED");
        for (String enumName : ENUM_FOR_RECORD.values()) {
            assertThat(enumName).as("管理端行视图的枚举名").startsWith("Admin");
        }
        // board 的 state 由 active 位推导：只有两格，而且没有对应的筛选参数（网关会响亮拒绝）
        assertThat(enums.get("AdminBoardState")).containsExactly("ACTIVE", "INACTIVE");
        assertThat(AdminStateVocabulary.domainOf("board")).isEmpty();
    }

    /**
     * 审计结论的筛选值域：它不挂在 {@link AdminStateVocabulary} 上（那一类是"某个 subject 的 state 列"），
     * 而是由 Spring 直接把参数绑到端口枚举 {@code OperationAuditGateway.StateFilter}。
     * 值域仍然要逐字逐序对上一遍，否则契约写四格、服务端只收三格，管理员按第四格筛就是 400。
     */
    @Test
    @DisplayName("审计结论筛选值域 = 端口枚举 StateFilter；响应侧只多一格登记过的 FAILED")
    void auditFilterStateMatchesThePortEnum() throws IOException {
        String yaml = readContract();
        List<String> declared = enumBlocks(yaml).get("AdminAuditFilterState");
        assertThat(declared).as("契约里没有 AdminAuditFilterState 枚举块（判据本身要能失败）").isNotNull();
        assertThat(declared)
                .as("契约筛选侧 ⇄ 服务端端口枚举")
                .containsExactlyElementsOf(names(OperationAuditGateway.StateFilter.values()));

        List<String> response = inlineStateEnum(yaml, "AuditLog");
        assertThat(response).as("筛选侧的每一格都必须读得回来").containsAll(declared);
        List<String> extra = new ArrayList<>(response);
        extra.removeAll(declared);
        assertThat(extra).as("响应侧多出的格子必须在此点名：多一格就意味着多一种「为什么筛不了」要写清")
                .containsExactly("FAILED");
    }

    @Test
    @DisplayName("历史匿名策略审批：专用 state 筛选、领域枚举和响应词表与契约精确一致")
    void legacyPolicyApprovalStateMatchesItsTypedFilterAndResponse() throws IOException {
        String yaml = readContract();
        String enumName = "AdminSecondhandLegacyPolicyApprovalState";
        List<String> declared = enumBlocks(yaml).get(enumName);
        assertThat(declared).as("契约必须声明历史匿名策略审批状态枚举").isNotNull();
        assertThat(stateFilterRoutes(yaml))
                .containsEntry("/api/v2/admin/secondhand/legacy-anonymous-policy-approvals", enumName);
        assertThat(names(com.feige.v2.commerce.port.SecondhandLegacyPolicyApprovalRepository.State.values()))
                .as("控制器 parseState 直接使用的领域枚举必须与筛选契约逐字逐序一致")
                .containsExactlyElementsOf(declared);
        assertThat(AdminStateVocabulary.SECONDHAND_LEGACY_POLICY_APPROVAL_STATE)
                .containsExactlyElementsOf(declared);
        assertThat(AdminStateVocabulary.emittedDomainOf("SecondhandLegacyPolicyApproval.state"))
                .containsExactlyElementsOf(declared);
        assertThat(stateRefOf(yaml, "SecondhandLegacyPolicyApproval"))
                .isEqualTo("#/components/schemas/" + enumName);
    }

    /**
     * 登记表的<b>键集</b>也要对账，不只是值。
     *
     * <p>多登记一个 subject（比如给 user 挂上内容的值域）不会让任何一条现有筛选变错，所以值对账
     * 看不见它；它等于单方面宣布"这一列可按值筛"，而那一列能不能筛由网关的 {@code filterable}
     * 判据决定。两边各自演进的结果是一格"边界放行、网关拒绝"的值域——管理员收到 400，
     * 而 400 的文案还念着一个服务端根本不认的 subject。这里拿契约当裁判：
     * 带 state 参数的管理端列表路由 ⇄ 登记表键集，多一格少一格都红。
     */
    @Test
    @DisplayName("登记表键集 = 契约里真的按 state 筛的那批 subject（audit-logs 走 StateFilter，另判）")
    void registeredSubjectsMatchContractStateRoutes() throws IOException {
        Map<String, String> routeToEnum = stateFilterRoutes(readContract());
        assertThat(routeToEnum).as("一枚 state 查询参数都没解析到——正则与契约写法脱节了").isNotEmpty();
        Map<String, String> enumToSubject = new LinkedHashMap<>();
        ENUM_FOR_SUBJECT.forEach((subject, enumName) -> enumToSubject.put(enumName, subject));

        List<String> fromContract = new ArrayList<>();
        for (Map.Entry<String, String> route : routeToEnum.entrySet()) {
            if (AUDIT_STATE_ROUTE.equals(route.getKey())) {
                continue;
            }
            if (TYPED_ERRAND_STATE_ROUTES.contains(route.getKey())) {
                continue;
            }
            String subject = enumToSubject.get(route.getValue());
            assertThat(subject)
                    .as("%s 的 state 参数指向 %s，那枚枚举没有对应的服务端登记项：新接一条筛选要同时登记 subject",
                            route.getKey(), route.getValue())
                    .isNotNull();
            fromContract.add(subject);
        }
        // 豁免不能是死的：审计那条路由若哪天不再带 state 参数，这条豁免就得跟着删
        assertThat(routeToEnum).as("豁免名单里的路由必须真的还带 state 参数").containsKey(AUDIT_STATE_ROUTE);
        for (String typed : TYPED_ERRAND_STATE_ROUTES) {
            assertThat(routeToEnum).as("豁免名单里的路由必须真的还带 state 参数").containsKey(typed);
        }
        // 契约允许多条管理端路由共用同一个 subject 词表（V4 起 /admin/orders 与 /admin/errand/orders
        // 的 state 都指向 AdminOrderState 联合词表——专项队列不另造第二套词汇）。所以两侧的对账
        // 都是"集合"对"集合"：契约里每条 state 筛选必须落在已登记 subject 内，且每个登记过的
        // subject 至少还有一条真实路由在用——多出的路由不红，失联的登记才红。
        assertThat(fromContract)
                .as("契约里每条按 state 筛的路由都必须落在已登记的 subject 词表内")
                .containsOnlyElementsOf(AdminStateVocabulary.registeredSubjects());
        assertThat(java.util.Set.copyOf(fromContract))
                .as("登记过的每个 subject 仍要有一条真实路由在用（登记不得失联）")
                .containsExactlyInAnyOrderElementsOf(AdminStateVocabulary.registeredSubjects());
    }

    /**
     * 认证状态这一格的值域<b>不是</b>管理端自造的一套词：它与身份侧共用的 {@code VerificationStatus}
     * 枚举逐字逐序相等（审核队列、访问策略、用户列表说的是同一件事，三处不许各有词汇），
     * 且契约的 {@code AdminUserRecord.verification} 既指向它、又是<b>必发</b>项。
     *
     * <p>必发这件事本身要钉住：网关那一格是 {@code coalesce} 出来的推导值，恒有值。若哪天有人把
     * {@code required} 里那一项撤掉，页面就得为「服务端到底发没发」再猜一次——§69 之前那条
     * capability 登记就是这么变成一坨说不清的文案的。
     */
    @Test
    @DisplayName("verification：值域 = 共用的 VerificationStatus；行 schema 指向它且列为必发")
    void verificationVocabularyIsTheSharedEnumAndRequiredOnTheRow() throws IOException {
        String yaml = readContract();
        List<String> declared = enumBlocks(yaml).get("VerificationStatus");
        assertThat(declared).as("契约里没有 VerificationStatus 枚举块（判据本身要能失败）").isNotNull();
        assertThat(AdminStateVocabulary.VERIFICATION)
                .as("服务端筛选值域 ⇄ 契约枚举：逐字且逐序")
                .containsExactlyElementsOf(declared);
        assertThat(refOf(yaml, "AdminUserRecord", "verification"))
                .as("行视图那一格用的是同一个词汇，不是内联抄一份")
                .isEqualTo("#/components/schemas/VerificationStatus");
        assertThat(requiredOf(yaml, "AdminUserRecord"))
                .as("契约把 verification 列为必发项")
                .contains("verification");
    }

    /**
     * 契约上每个<b>必发</b>字段都得在对应的行视图 record 里真有一格。
     *
     * <p>这一条盯的是"契约说了算、交付层兑现不了"的方向：往 schema 里加一格 required 而不动 record，
     * 类型对账（{@code check-api-types.mjs}）与运行时序列化都不会红——Jackson 只是少发一个字段，
     * 页面拿到 {@code undefined} 然后按"没有这一格"渲染。§69 的 {@code users#verification}
     * 登记（{@code AdminUserView} 里根本没那个分量）就是这一类问题，只是当时方向反过来。
     */
    @Test
    @DisplayName("行视图 record 的分量 ⊇ 契约 required：声明必发的字段不许交付层没有")
    void everyRequiredContractPropertyHasAViewComponent() throws IOException {
        String yaml = readContract();
        Map<String, String> viewForSchema = ordered(
                "AdminContentRecord", "AdminContentView",
                "AdminUserRecord", "AdminUserView",
                "AdminOrderRecord", "AdminOrderView",
                "Board", "BoardView",
                "Announcement", "AnnouncementView",
                "PageTemplate", "PageTemplateView",
                "Activity", "ActivityView",
                "Course", "CourseView",
                "Rating", "RatingView",
                "Feedback", "FeedbackView",
                "AuditLog", "AuditLogView");
        for (Map.Entry<String, String> entry : viewForSchema.entrySet()) {
            List<String> viewComponents = viewComponents(entry.getValue());
            assertThat(viewComponents)
                    .as("找不到 %s：record 改名或挪走了，这条对账得跟着改而不是静默跳过", entry.getValue())
                    .isNotEmpty();
            assertThat(viewComponents)
                    .as("%s 的必发字段必须各有一格视图分量（缺哪个就是页面拿到 undefined 的那个字段）",
                            entry.getKey())
                    .containsAll(requiredOf(yaml, entry.getKey()));
        }
    }

    /** 反射 {@code V2AdminReadController} 的嵌套 record 分量清单；类不存在返回空表，由调用方那条断言判红。 */
    private static List<String> viewComponents(String simpleName) {
        for (Class<?> nested : V2AdminReadController.class.getDeclaredClasses()) {
            if (nested.getSimpleName().equals(simpleName) && nested.isRecord()) {
                return java.util.Arrays.stream(nested.getRecordComponents())
                        .map(java.lang.reflect.RecordComponent::getName).toList();
            }
        }
        return List.of();
    }

    // ------------------------------------------------------------------ 读契约

    /** 从模块目录或仓库根往上找契约；<b>找不到就抛</b>，不返回 null 让用例假绿。 */
    private static String readContract() throws IOException {
        Path cursor = Path.of(System.getProperty("user.dir")).toAbsolutePath();
        for (Path dir = cursor, up = null; dir != null && !dir.equals(up); up = dir, dir = dir.getParent()) {
            Path candidate = dir.resolve("packages").resolve("api-contract").resolve("openapi.yaml");
            if (Files.isRegularFile(candidate)) {
                // 行尾归一化：Windows 下并行编辑会把文件写回 CRLF，正则按 \n 定块边界会整体脱靶
                return Files.readString(candidate).replace("\r\n", "\n");
            }
        }
        throw new AssertionError("找不到 packages/api-contract/openapi.yaml（从 " + cursor
                + " 往上找）——契约核对不能因为读不到文件就跳过");
    }

    /**
     * {@code Name:\n  type: string\n  [其他键…]\n  enum: [A, B]} ⇒ 枚数名 → 值列表（保持声明顺序）。
     *
     * <p>中间允许夹 {@code description} 等兄弟键（{@code VerificationStatus} 就夹了一条），但每个夹着的
     * 键都必须是 6 空格缩进——4 空格开头就是下一个 schema，所以这一段永远跨不出当前块。
     */
    private static Map<String, List<String>> enumBlocks(String yaml) {
        Map<String, List<String>> blocks = new LinkedHashMap<>();
        Matcher matcher = Pattern.compile("(?m)^ {4}(\\w+):\\n(?: {6}\\w+:.*\\n)*? {6}enum: \\[([^\\]]*)\\]")
                .matcher(yaml);
        while (matcher.find()) {
            List<String> values = new ArrayList<>();
            for (String token : matcher.group(2).split(",")) {
                if (!token.isBlank()) {
                    values.add(token.trim());
                }
            }
            blocks.put(matcher.group(1), List.copyOf(values));
        }
        assertThat(blocks).as("一枚枚举都没解析到——正则与契约写法脱节了").isNotEmpty();
        assertThat(blocks).as("契约里至少该有管理端这七枚枚举").containsKeys(ENUM_FOR_SUBJECT.values()
                .toArray(String[]::new));
        return blocks;
    }

    /** 在某个 schema 块里找 {@code state: { $ref: ... }}；块边界是下一个"四空格开头的键"。 */
    private static String stateRefOf(String yaml, String schemaName) {
        return refOf(yaml, schemaName, "state");
    }

    /** 某个 schema 里 {@code prop: { $ref: '…' }} 的指向；解析不到就失败（不返回 null 让用例假绿）。 */
    private static String refOf(String yaml, String schemaName, String prop) {
        String block = schemaBlock(yaml, schemaName);
        Matcher ref = Pattern.compile("\\b" + prop + ": \\{ \\$ref: '([^']+)' \\}").matcher(block);
        assertThat(ref.find()).as("%s.%s 找不到 $ref（块=%s）".formatted(schemaName, prop, block.trim())).isTrue();
        return ref.group(1);
    }

    /** 某个 schema 的 {@code required: [...]} 清单（保持声明顺序）。 */
    private static List<String> requiredOf(String yaml, String schemaName) {
        Matcher required = Pattern.compile("(?m)^ {6}required: \\[([^\\]]*)\\]")
                .matcher(schemaBlock(yaml, schemaName));
        assertThat(required.find())
                .as("%s 没有 required 清单：一个「必发字段」都没声明的响应 schema 不值得核对".formatted(schemaName))
                .isTrue();
        List<String> names = new ArrayList<>();
        for (String token : required.group(1).split(",")) {
            if (!token.isBlank()) {
                names.add(token.trim());
            }
        }
        return List.copyOf(names);
    }

    /** 某个 schema 的 {@code state} 若是**内联**枚举（不是 $ref），按声明顺序读出它的取值。 */
    private static List<String> inlineStateEnum(String yaml, String schemaName) {
        Matcher inline = Pattern.compile("(?m)^ {8}state:\\n {10}type: string\\n {10}enum: \\[([^\\]]*)\\]")
                .matcher(schemaBlock(yaml, schemaName));
        assertThat(inline.find())
                .as("%s.state 不是「内联枚举」形状：契约改写了写法，这条判据就得跟着改，不能默默返回空", schemaName)
                .isTrue();
        List<String> values = new ArrayList<>();
        for (String token : inline.group(1).split(",")) {
            if (!token.isBlank()) {
                values.add(token.trim());
            }
        }
        return List.copyOf(values);
    }

    /**
     * 契约里带 state 查询参数的管理端列表路由 ⇒ 路由 → 该参数的枚举名。
     *
     * <p>只认本仓库那 8 条的统一形状（{@code - name: state / in: query / required: false /
     * schema: { $ref }}）；写法换了就一枚都解析不到，调用方那条"空分母"断言会当场失败——
     * 一个静默返回空集的契约核对比没有核对更坏。
     */
    private static Map<String, String> stateFilterRoutes(String yaml) {
        // 块边界必须是**所有**顶层路径，不只管理端那几条：只匹配 /admin/ 的话，
        // 一条管理端路由的块会一路吞掉中间的公开路由，把公开列表的 state 参数记到管理端头上
        // （本机实测：/api/v2/admin/schools/{id}/access-policy 认领了 /api/v2/errand/orders 的 ErrandOrderState）
        Matcher anchor = Pattern.compile("(?m)^ {2}(/api/v2/[^:]+):\\n").matcher(yaml);
        List<String> paths = new ArrayList<>();
        List<Integer> blockStarts = new ArrayList<>();
        while (anchor.find()) {
            paths.add(anchor.group(1));
            blockStarts.add(anchor.start());
        }
        Pattern state = Pattern.compile("- name: state\\n\\s+in: query\\n\\s+required: false\\n"
                + "\\s+schema: \\{ \\$ref: '#/components/schemas/(\\w+)' \\}");
        Map<String, String> routes = new LinkedHashMap<>();
        for (int index = 0; index < paths.size(); index++) {
            if (!paths.get(index).startsWith("/api/v2/admin/")) {
                continue;
            }
            int from = blockStarts.get(index);
            int to = index + 1 < paths.size() ? blockStarts.get(index + 1) : yaml.length();
            Matcher matcher = state.matcher(yaml.substring(from, to));
            while (matcher.find()) {
                routes.put(paths.get(index), matcher.group(1));
            }
        }
        return routes;
    }

    /** schema 块的边界：从 {@code ^    Name:} 到下一个"四空格开头的键"。 */
    private static String schemaBlock(String yaml, String schemaName) {
        Matcher anchor = Pattern.compile("(?m)^ {4}" + schemaName + ":\\n").matcher(yaml);
        assertThat(anchor.find()).as("契约里没有 schema %s", schemaName).isTrue();
        int from = anchor.end();
        // 属性行是 8 空格缩进，所以"换行 + 恰好 4 空格 + 非空格"才是下一个 schema 的起点
        Matcher next = Pattern.compile("(?m)\\n {4}[^ ]").matcher(yaml);
        int end = next.find(from) ? next.start() : yaml.length();
        return yaml.substring(from, end);
    }

    private static List<String> names(Enum<?>[] values) {
        return List.of(values).stream().map(Enum::name).toList();
    }

    private static Map<String, String> ordered(String... pairs) {
        Map<String, String> map = new LinkedHashMap<>();
        for (int index = 0; index < pairs.length; index += 2) {
            map.put(pairs[index], pairs[index + 1]);
        }
        // 不套 Map.copyOf：它会打乱声明顺序，失败信息就变成随机顺序了
        return java.util.Collections.unmodifiableMap(map);
    }
}
