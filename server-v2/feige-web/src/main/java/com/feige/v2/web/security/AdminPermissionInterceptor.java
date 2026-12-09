package com.feige.v2.web.security;

import java.util.List;
import java.util.Collections;
import com.feige.v2.identity.application.AdminPermissionCatalog;
import java.util.regex.Pattern;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.identity.application.AdminPermissionService;
import com.feige.v2.kernel.error.ErrorCode;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.servlet.HandlerInterceptor;

/**
 * 管理端细粒度权限闸（V72）：路径+方法 → 权限键注册表，逐请求强制。
 *
 * <p>与 {@code V2AdminRequests} 的分工是刻意的：那条是"是不是管理角色"的粗闸（认证 + 角色族），
 * 本类是"这个功能这个角色能不能碰"的细闸。内置角色过固定权限集（与旧粗闸等价或更细），
 * 被指派自定义角色的账号只放行其角色键集——这就是"不同的人看到/能操作的内容不一样"的强制点。
 * 展示层（菜单过滤）只是体验优化，这里才是裁决者。
 *
 * <p>注册表规则：<b>更具体的模式在前，首个命中生效</b>（如 {@code /admin/users/{id}/role}
 * 必须排在 {@code /admin/users/**} 之前，否则角色指派会被用户处置键吃掉）。
 * 键一律取自 {@code AdminPermissionCatalog}；注册表与目录的对应关系由
 * {@code AdminPermissionRegistryTest} 钉住（每条规则键必须真实存在于目录）。
 */
public final class AdminPermissionInterceptor implements HandlerInterceptor {

    /**
     * 细闸放行标记（请求属性）：持有自定义角色的账号基础角色可能是 STUDENT——细闸按角色键集
     * 放行后，由 {@code V2AdminRequests} 的粗闸读到本标记让路，否则"指派了角色也进不了管理端"。
     * 只有 source=CUSTOM 时打标；内置角色路径为走既有粗闸口径。
     */
    public static final String ATTR_CUSTOM_ROLE = "v2.admin.custom-role-passed";
    private static final String EFFECTIVE_PERMISSIONS = AdminPermissionInterceptor.class.getName() + ".permissions";

    public static boolean hasPermission(HttpServletRequest request, String key) {
        return request.getAttribute(EFFECTIVE_PERMISSIONS) instanceof AdminPermissionService.EffectivePermissions effective
                && effective.keys().contains(key);
    }

    /** 一条注册规则：方法为 null 表示不限方法（同键读写）；pattern 是 Ant 风格。 */
    private record Rule(String method, String pattern, List<String> keys, boolean requireAll) {
        Rule(String method, String pattern, String... keys) {
            this(method, pattern, List.of(keys), false);
        }

        static Rule all(String method, String pattern, String... keys) {
            return new Rule(method, pattern, List.of(keys), true);
        }
    }

    private static final List<Rule> RULES = List.of(
            // ---- 角色管理（必须排在 /admin/users/** 之前：/users/{accountId}/role 是角色指派，不是用户处置）
            new Rule("PUT", "/api/v2/admin/users/*/role", "roles.assign"),
            new Rule("GET", "/api/v2/admin/users/*/role", "roles.read"),
            new Rule(null, "/api/v2/admin/permissions", "roles.read"),
            new Rule("GET", "/api/v2/admin/roles/**", "roles.read"),
            new Rule(null, "/api/v2/admin/roles/**", "roles.manage"),

            // ---- 用户与认证
            new Rule("GET", "/api/v2/admin/users", "users.read"),
            new Rule("GET", "/api/v2/admin/users/*/errand-profile", "users.read"),
            // 档案/时间线/成长画像是只读视图：与列表同权（users.read）。
            // 少了这三条会掉进下面的 users/** → users.act，"只读管理员"打开抽屉整片 403。
            new Rule("GET", "/api/v2/admin/users/*", "users.read"),
            new Rule("GET", "/api/v2/admin/users/*/timeline", "users.read"),
            new Rule("GET", "/api/v2/admin/users/*/growth", "users.read"),
            // 私信治理查看（2026-10-24）：PII 高敏读单列一枚键，必须排在 /users/** 之前
            // （首个命中生效——被 users.act 吃掉等于把聊天记录查看权交给所有能处置用户的角色）。
            new Rule("GET", "/api/v2/admin/users/*/dm-conversations", "users.dm-view"),
            new Rule("GET", "/api/v2/admin/users/*/dm-messages", "users.dm-view"),
            new Rule("GET", "/api/v2/admin/reports/*/dm-evidence", "users.dm-view"),
            Rule.all("GET", "/api/v2/admin/feedback/*/dm-evidence", "feedback.manage", "users.dm-view"),
            Rule.all("POST", "/api/v2/admin/feedback/*/dm-evidence", "feedback.manage", "users.dm-view"),
            new Rule("GET", "/api/v2/admin/users/*/sanctions", "users.sanctions.read"),
            new Rule("POST", "/api/v2/admin/users/*/sanctions/preview", "users.sanctions.read"),
            new Rule("POST", "/api/v2/admin/users/*/sanctions", "users.sanctions.manage"),
            new Rule("POST", "/api/v2/admin/users/*/sanctions/*/revoke", "users.sanctions.manage"),
            new Rule("GET", "/api/v2/admin/sanction-appeals", "users.sanctions.read"),
            new Rule("POST", "/api/v2/admin/sanction-appeals/*/decision", "users.sanctions.manage"),
            new Rule(null, "/api/v2/admin/users/**", "users.act"),
            new Rule(null, "/api/v2/admin/verifications/**", "verifications.review"),
            new Rule(null, "/api/v2/admin/schools/*/access-policy", "access.policy"),
            new Rule(null, "/api/v2/admin/schools/*/access-policy/workspace", "access.policy"),
            new Rule(null, "/api/v2/admin/schools/*/access-policy/workspace/preview", "access.policy"),
            new Rule(null, "/api/v2/admin/campuses**", "access.policy"),

            // ---- 论坛社区
            // 批量处置（V85 接线）本质是内容审核的批量形态：走 forum.contents，不能因为路径是
            // 单数 content 就漏到粗闸（那样版主之外的内置角色也能批量下架/删内容）。
            new Rule(null, "/api/v2/admin/content/batch-action", "forum.contents"),
            new Rule(null, "/api/v2/admin/contents**", "forum.contents"),
            new Rule(null, "/api/v2/admin/comments/**", "forum.contents"),
            // ---- 媒体审核（P0-4）
            //
            // 原先这条挂在 forum.contents 之下，那时它只覆盖媒体**读侧**（素材库、预览签名），
            // 那是低代码编辑器的附属能力。现在它多了一件写侧的事：审核决策会把媒体判成 APPROVED，
            // 而 APPROVED 正是跑腿取货/送达证据与内容封面的可见前提——判错一次的后果是
            // 违规图片进入数十个业务位面。审核权必须能与文字审核分开授予，所以移出 forum.contents。
            new Rule(null, "/api/v2/admin/media/**", "media.review"),
            new Rule(null, "/api/v2/admin/reports**", "forum.reports"),
            // 内容治理申诉裁决（W2-I-P1-002）：与举报裁决同属治理链但单列一枚键——
            // 能裁决举报的人不一定该复核申诉（两把闸分开授予，与 media.review 拆分同理）。
            new Rule(null, "/api/v2/admin/appeals**", "forum.appeals"),
            new Rule(null, "/api/v2/admin/topics**", "forum.topics"),
            new Rule(null, "/api/v2/admin/boards**", "forum.boards"),
            // 本地敏感词库（V82）：词表直接决定发布链路本地过滤行为，单列一枚键，
            // 不搭 forum.contents 的车（管文字审核的人不一定该管过滤词表）。
            new Rule(null, "/api/v2/admin/sensitive-words**", "forum.sensitive-words"),
            // 论坛设置中心写的是 GLOBAL 单行 forum_setting（无 tenant_id，一行管全平台开关），
            // 因此这一枚键不能靠在 SCHOOL 角色上（W3-F-P1-001）。规则挂 settings 单点及其子路径
            // （变更历史 /forum/settings/history 是同一份数据的只读投影，必须同一枚键），
            // 不用 /forum/** 前缀——将来论坛侧新增管理端点不该被"改全局开关"这枚键顺手挡住。
            new Rule(null, "/api/v2/admin/forum/settings**", "forum.settings"),

            // ---- 人工审核推送（V82）：SSE 订阅与概况队列读同一权限域（收到推送后重拉的
            // 就是 stats/overview 的 queues）——能看概况的人才能订阅队列提醒。
            new Rule(null, "/api/v2/admin/review-notifications/**", "overview.read"),

            // ---- 跑腿配送（riders 先于工作台；config/zones 是配置面）
            Rule.all("GET", "/api/v2/admin/errand/riders/*/documents", "errand.riders",
                    AdminPermissionCatalog.ERRAND_RIDER_DOCUMENTS),
            new Rule("GET", "/api/v2/admin/errand/riders/*/finance", "trade.orders"),
            new Rule(null, "/api/v2/admin/errand/riders**", "errand.riders"),
            new Rule(null, "/api/v2/admin/errand/config/**", "errand.settings"),
            new Rule(null, "/api/v2/admin/errand/zones**", "errand.settings"),
            new Rule(null, "/api/v2/admin/errand/policy**", "errand.settings"),
            // 二手闲置跑腿计价虽挂在跑腿控制器路径下，产品归属二手交易设置，不能被订单粗闸吞掉。
            new Rule(null, "/api/v2/admin/errand/secondhand-pricing**", "secondhand.settings"),
            new Rule("POST", "/api/v2/admin/errand/orders/*/dispute/resolve",
                    AdminPermissionCatalog.ERRAND_RESOLVE_DISPUTE),
            new Rule("POST", "/api/v2/admin/errand/orders/*/post-completion-dispute/resolve",
                    AdminPermissionCatalog.ERRAND_RESOLVE_DISPUTE),
            new Rule("POST", "/api/v2/admin/errand/orders/*/rider-default", AdminPermissionCatalog.ERRAND_RIDER_DEFAULT),
            new Rule("GET", "/api/v2/admin/errand/orders/*/action-preview", "errand.orders", "trade.orders",
                    "errand.funds.refund", "errand.funds.cancel", "errand.funds.complete",
                    "errand.funds.retry-earnings", "errand.funds.resolve-dispute", "errand.funds.rider-default"),
            new Rule("GET", "/api/v2/admin/errand/orders/*/finance", "trade.orders"),
            new Rule("GET", "/api/v2/admin/errand/orders/*/finance/facts", "trade.orders"),
            new Rule("GET", "/api/v2/admin/errand/orders/*/finance/actions/*", "trade.orders"),
            Rule.all("POST", "/api/v2/admin/errand/orders/*/contact", "errand.orders",
                    AdminPermissionCatalog.ERRAND_CONTACT),
            Rule.all("GET", "/api/v2/admin/errand/orders/*/handoff/history", "errand.orders",
                    AdminPermissionCatalog.ERRAND_LOCATION),
            Rule.all("POST", "/api/v2/admin/errand/orders/*/receipt-code/reset", "errand.orders",
                    AdminPermissionCatalog.ERRAND_RECEIPT_RESET),
            new Rule(null, "/api/v2/admin/errand/**", "errand.orders"),

            // ---- 二手闲置
            new Rule(null, "/api/v2/admin/secondhand/listings**", "secondhand.review"),
            new Rule(null, "/api/v2/admin/secondhand/appeals**", "secondhand.review"),
            new Rule(null, "/api/v2/admin/secondhand/legacy-republish-consents**", "secondhand.review"),
            new Rule(null, "/api/v2/admin/secondhand/users/**", "secondhand.profile"),
            new Rule(null, "/api/v2/admin/secondhand/settings", "secondhand.settings"),
            new Rule("GET", "/api/v2/admin/secondhand/settings/seller-count-preview", "secondhand.settings"),
            new Rule("POST", "/api/v2/admin/secondhand/settings/channel-fee-preview", "secondhand.settings"),
            new Rule("POST", "/api/v2/admin/secondhand/campaigns/preview", "secondhand.settings"),
            new Rule(null, "/api/v2/admin/secondhand/meeting-places", "secondhand.settings"),
            new Rule("GET", "/api/v2/admin/secondhand/campuses", "secondhand.settings", "overview.read"),
            new Rule("PUT", "/api/v2/admin/secondhand/campuses", "secondhand.settings"),
        // V173 售后冻结天数：与全局设置共用一枚权限，运营自己配
        new Rule(null, "/api/v2/admin/secondhand/payout-hold", "secondhand.settings"),
        new Rule(null, "/api/v2/admin/secondhand/order-image-retention/settings", "secondhand.settings"),
        new Rule(null, "/api/v2/admin/secondhand/order-image-retention/orders/**", "trade.orders"),
        // V182 议价时限（还价有效期 / 接受后下单窗口）：与全局设置同权
        new Rule(null, "/api/v2/admin/secondhand/trade-timing", "secondhand.settings"),
        // V183 交易节点时限（兜底放款等待 / 仲裁举证窗）：与全局设置同权
        new Rule(null, "/api/v2/admin/secondhand/trade-nodes", "secondhand.settings"),
            new Rule(null, "/api/v2/admin/secondhand/legacy-anonymous-notice-policy", "secondhand.settings"),
            new Rule("GET", "/api/v2/admin/secondhand/legacy-anonymous-policy-approvals",
                    "secondhand.settings", "secondhand.retention.approve"),
            new Rule("POST", "/api/v2/admin/secondhand/legacy-anonymous-policy-approvals", "secondhand.settings"),
            new Rule("POST", "/api/v2/admin/secondhand/legacy-anonymous-policy-approvals/*/decision",
                    "secondhand.retention.approve"),
            new Rule("GET", "/api/v2/admin/secondhand/legacy-anonymous-overdue-audits",
                    "secondhand.retention.audit"),
                // 类目/成色是交易配置面：与交易设置同权（运营维护，不涉及审核判断）
            new Rule(null, "/api/v2/admin/secondhand/comments**", "secondhand.review"),
            new Rule(null, "/api/v2/admin/secondhand/categories**", "secondhand.settings"),
            new Rule(null, "/api/v2/admin/secondhand/conditions**", "secondhand.settings"),
            // 争议列表与裁决落在订单治理面：裁决会改订单状态并触发退款，与 /admin/orders 同权
            new Rule(null, "/api/v2/admin/secondhand/disputes**", "trade.orders"),
            // 佣金对账（V113）：只读费用快照 + 平台收入合计，单列一枚键（运营对账岗专用）
            new Rule("GET", "/api/v2/admin/secondhand/fee-snapshots", "secondhand.fees"),
            new Rule(null, "/api/v2/admin/secondhand/channel-complaints**", "secondhand.complaints"),

            // ---- 交易与订单
            new Rule("POST", "/api/v2/admin/orders", "trade.orders", "errand.orders", AdminPermissionCatalog.ERRAND_REFUND,
                    AdminPermissionCatalog.ERRAND_CANCEL, AdminPermissionCatalog.ERRAND_COMPLETE,
                    AdminPermissionCatalog.ERRAND_RETRY_EARNINGS, AdminPermissionCatalog.ERRAND_RESOLVE_DISPUTE,
                    AdminPermissionCatalog.ERRAND_RIDER_DEFAULT),
            new Rule(null, "/api/v2/admin/orders**", "trade.orders"),
            // 审批中心（V129）：申请/复核的就是订单强操作（退款/放款/仲裁），与订单治理同权；
            // 单列路径是为了让"能看订单"与"能替别人担保"仍可被自定义角色分开授予。
            new Rule(null, "/api/v2/admin/approvals**", "trade.orders"),
            new Rule(null, "/api/v2/admin/ratings**", "trade.ratings"),
            // ---- 积分商城（V135）：柜台核销/撤销与目录配置是两拨人，具体路径必须排在通配之前
            new Rule(null, "/api/v2/admin/rewards/redemptions**", "growth.redemptions"),
            new Rule("POST", "/api/v2/admin/rewards/fulfillments", "growth.redemptions"),
            new Rule(null, "/api/v2/admin/rewards**", "growth.rewards"),
            // 提现队列与裁决（V77）：资金面单列，财务运营/校级/平台按目录授权
            new Rule(null, "/api/v2/admin/withdrawals**", "finance.withdrawals"),
            // 资金流水（本校全账本分录，只读）：与提现同组不同权，按租户读当前校区账
            new Rule("PUT", "/api/v2/admin/funds/merchant-statements/*/policy", "finance.statement.manage"),
            new Rule(null, "/api/v2/admin/funds/**", "finance.ledger"),

            // ---- 小程序运营（drafts/revisions 是装修面，发布面单列）
            // 页面列表是发布与装修共用的读入口：只认 miniapp.pages 会把"只会装修"的自定义角色
            // 挡在编辑器外（列表 403，编辑器打不开）——任一键即可读，写与详情仍走 miniapp.editor。
            new Rule("GET", "/api/v2/admin/pages", "miniapp.pages", "miniapp.editor"),
            new Rule(null, "/api/v2/admin/pages/**", "miniapp.editor"),
            new Rule(null, "/api/v2/admin/announcements**", "miniapp.announcements"),
            new Rule(null, "/api/v2/admin/activities**", "miniapp.activities"),
            // 报名事实（V94）与活动同属一个功能面：名单是 activities 的子资源，但签到核销按
            // signupId 定位（检票口扫的是报名行），路径只能挂在 activity-signups 下。
            // 给同一个权限键而不是新开一个键——运营现场"能看名单"与"能核销"是同一个岗位
            new Rule(null, "/api/v2/admin/activity-signups**", "miniapp.activities"),
            new Rule(null, "/api/v2/admin/courses**", "miniapp.courses"),
            // 广告位投放（V85 接线）：契约 x-roles 只放 SCHOOL_ADMIN/PLATFORM_ADMIN，
            // 不能落回粗闸让版主/财务也能建外链投放位（AdSlot 只校验 http/https）。
            new Rule(null, "/api/v2/admin/ad-slots**", "miniapp.ad-slots"),
            // 底部导航配置（V107）：改的是全局底栏（items≤5 + 样式），单列一枚键，
            // 不搭 miniapp.pages 的车（页面发布是发布单流，导航配置是运营样式面）。
            new Rule(null, "/api/v2/admin/nav-config**", "miniapp.nav"),
            // 原生页皮肤（V159）：改的是原生页页面级令牌，属于"页面外观"面——与装修编辑器
            // 同岗（miniapp.editor），不另开权限键，避免运营被两套授权割裂。
            new Rule(null, "/api/v2/admin/page-skins**", "miniapp.editor"),
            // 协议表是 GLOBAL；读取可由授权校级管理员执行，所有写入限平台管理员。
            new Rule("PUT", "/api/v2/admin/agreements/*", "miniapp.agreements.publish"),
            new Rule("POST", "/api/v2/admin/agreements", "miniapp.agreements.publish"),
            new Rule(null, "/api/v2/admin/agreements/*/publish", "miniapp.agreements.publish"),
            new Rule(null, "/api/v2/admin/agreements/*/offline", "miniapp.agreements.publish"),
            new Rule("POST", "/api/v2/admin/agreements/*/schedule", "miniapp.agreements.publish"),
            new Rule("POST", "/api/v2/admin/agreements/*/schedule/*/cancel", "miniapp.agreements.publish"),
            new Rule(null, "/api/v2/admin/agreements/actions/*", "miniapp.agreements.publish"),
            new Rule(null, "/api/v2/admin/agreements**", "miniapp.agreements"),
            // 通知渠道配置（V111）：改的是微信模板 ID/路由/三路开关，投递行为全局生效，
            // 单列一枚键，不搭公告/协议的车（与契约 x-roles [SCHOOL_ADMIN, PLATFORM_ADMIN] 对齐）。
            new Rule(null, "/api/v2/admin/notification-channels**", "miniapp.notifications"),
            // 运营推送（V126）：活动通知全校——与通知渠道配置同域（miniapp.notifications），
            // 范围裁决在应用层：校级管理员收窄本校、平台管理员可跨校。
            new Rule(null, "/api/v2/admin/push-tasks**", "miniapp.notifications"),

            // ---- 安全中心（V86/V88/V91）：这三组端点读/写的是平台级 GLOBAL 安全配置，
            // 不能落到粗闸吃"任意管理角色"口径（粗闸放行 MODERATOR/FINANCE_OPERATOR）。
            // 键在 AdminPermissionCatalog.GROUP_SECURITY；security.policy / security.ip-whitelist
            // 只授予平台管理员，security.login-logs 保留校级管理员的"本校视图"读权。
            new Rule("GET", "/api/v2/admin/security/login-logs", "security.login-logs"),
            new Rule("GET", "/api/v2/admin/security/policy", "security.policy"),
            new Rule("PUT", "/api/v2/admin/security/policy", "security.policy"),
            new Rule(null, "/api/v2/admin/security/ip-whitelist**", "security.ip-whitelist"),

            // ---- 客服 / AI / 监控 / 设置
            new Rule(null, "/api/v2/admin/feedback**", "feedback.manage"),
            // 平台客服联系方式（V137）：换/清微信客服二维码、改公告——C 端引导面全平台可见，
            // 单列一枚键（contact.manage，见 AdminPermissionCatalog.GROUP_SERVICE），
            // 不搭 feedback.manage 的车（处理工单的人不一定管对外引导面）。
            new Rule(null, "/api/v2/admin/contact-config**", "contact.manage"),
            new Rule(null, "/api/v2/admin/audit-logs**", "monitor.audit"),
            // V120 客户端错误上报查看/处置：监控域，与操作审计同键
            new Rule(null, "/api/v2/admin/client-errors**", "monitor.audit"),
            new Rule(null, "/api/v2/admin/exports**", "monitor.exports"),
            new Rule(null, "/api/v2/admin/stats/**", "overview.read"),
            // 运营驾驶舱系统面板（V2 概况重做）：服务器/数据库/存储容量是运维事实，
            // 与统计同键——能看运营概况的人必须能判断"这屏数字背后的机器是否健康"。
            new Rule(null, "/api/v2/admin/system/**", "overview.read"),
            // V119 凭据保险柜：保存/启停是平台级资金面动作，细粒度键先于下面的粗闸
            //（粗闸 settings.payment 只覆盖状态查看；写路径必须持 settings.payment.manage）。
            // 渠道名按段通配：控制器接受 WECHAT_FALLBACK 等别名并映射回主渠道，
            // 按字面量登记两个名字会让别名落进 settings/** 粗闸（校级管理员可改全平台凭据）。
            new Rule(null, "/api/v2/admin/settings/payment-channels/*/config", "settings.payment.manage"),
            new Rule(null, "/api/v2/admin/settings/payment-channels/*/enable", "settings.payment.manage"),
            new Rule(null, "/api/v2/admin/settings/payment-channels/*/disable", "settings.payment.manage"),
            new Rule(null, "/api/v2/admin/settings/**", "settings.payment"));

    private final AdminPermissionService permissions;
    private final com.feige.v2.identity.port.AuditTrailPort audit;
    private final com.feige.v2.kernel.time.TimeProvider time;

    public AdminPermissionInterceptor(AdminPermissionService permissions,
                                      com.feige.v2.identity.port.AuditTrailPort audit,
                                      com.feige.v2.kernel.time.TimeProvider time) {
        this.permissions = permissions;
        this.audit = audit;
        this.time = time;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        Scope scope = resolveScope(request);
        Rule matched = scope.rule();
        if (matched == null) {
            // 注册表未覆盖的管理端路径：继续走既有粗闸（V2AdminRequests），不在细闸里放行。
            // resolveScope 只对"原始 URI 不含编码字符的普通未命中"返回 null；
            // 畸形转义与带 %/; 却没命中的可疑形状在它内部就已经拒绝。
            return true;
        }
        ActiveTenant actor = V2Requests.tenant(request);
        var effective = permissions.effectivePermissions(actor);
        boolean permitted = matched.requireAll() ? effective.keys().containsAll(matched.keys())
                : !Collections.disjoint(effective.keys(), matched.keys());
        if (!permitted) {
            // 拒绝必留痕：合法用户点错是噪音，但"持管理会话反复撞无权接口"是账号被盗最直接的信号，
            // 没有这条 DENY 行，入侵排查只能靠访问日志倒推。
            // 审计记的是规范化后的路径——排查者要看到的是"他其实在撞哪条规则"，不是编码噪声。
            String required = String.join(matched.requireAll() ? " 和 " : " 或 ", matched.keys());
            String reason = "缺少权限: " + required;
            String key = matched.keys().getFirst();
            if (key.equals(AdminPermissionCatalog.ERRAND_RESOLVE_DISPUTE)
                    || key.equals(AdminPermissionCatalog.ERRAND_RIDER_DEFAULT)) {
                String target = scope.path().substring("/api/v2/admin/errand/orders/".length()).split("/", 2)[0];
                if (com.feige.v2.kernel.id.PublicId.isValid(target)) {
                    String action = key.equals(AdminPermissionCatalog.ERRAND_RIDER_DEFAULT)
                            ? "ERRAND_RIDER_DEFAULT" : "ERRAND_DISPUTE_RESOLVE";
                    audit.deny(actor, action, "errand_order", target, reason, time.now(),
                            com.feige.v2.web.error.TraceIdFilter.of(request));
                    throw ErrorCode.ACCESS_DENIED.of(reason);
                }
            }
            deny(request, actor, scope.path(), reason);
        }
        request.setAttribute(EFFECTIVE_PERMISSIONS, effective);
        if ("CUSTOM".equals(effective.source())) {
            request.setAttribute(ATTR_CUSTOM_ROLE, Boolean.TRUE);
        }
        return true;
    }

    /** 取坐标的结果：path 为解码并折叠后的规范化路径，rule 为 null 表示注册表未覆盖。 */
    private record Scope(String path, Rule rule) {
    }

    /**
     * 把请求翻成"细闸眼中的那条路径"并按注册表取规则。
     *
     * <p>两条不再 fail-open 的分支：
     * <ol>
     *   <li>{@link #canonicalize} 解不开（畸形 % 转义或 % 后面不是合法 UTF-8）——此时容器把请求
     *       路由到哪条 handler 我们无法确定，放行等于让解码器替权限闸做决定；</li>
     *   <li>原始 URI 含 {@code %} 或 {@code ;} 而规范化后仍未命中——出现了规则表没覆盖的可疑
     *       编码形状（走私者正在试探哪种编码能绕开某条规则），拒绝并按 ACCESS_DENIED 留痕。</li>
     * </ol>
     * 不含编码字符的普通未命中路径维持既有口径：返回 null 交回 {@code V2AdminRequests} 粗闸，
     * 否则未登记路径会被一律打红。
     */
    private Scope resolveScope(HttpServletRequest request) {
        String rawPath = request.getRequestURI();
        String path;
        try {
            path = canonicalize(rawPath);
        } catch (IllegalArgumentException malformed) {
            deny(request, currentActor(request), rawPath,
                    "路径编码畸形，细闸拒绝解析: " + clip(rawPath), malformed);
            return new Scope(rawPath, null); // 不可达：deny 必抛
        }
        Rule matched = match(request.getMethod(), path);
        if (matched != null || !hasEncodedShape(rawPath)) {
            return new Scope(path, matched);
        }
        deny(request, currentActor(request), path,
                "编码路径未命中权限注册表，拒绝按未登记路径放行: " + clip(rawPath));
        return new Scope(path, null); // 不可达：deny 必抛
    }

    /**
     * 显式拒绝：留痕（有登录态时）+ 抛 ACCESS_DENIED。
     * 无登录态的编码探测不伪造审计主体——粗闸那条链本来就会把它按 TENANT_CONTEXT_MISSING 拒掉，
     * 这里只保证"绝不因为规则表没命中就静默放行"。
     */
    private void deny(HttpServletRequest request, ActiveTenant actor, String path, String reason) {
        deny(request, actor, path, reason, null);
    }

    private void deny(HttpServletRequest request, ActiveTenant actor, String path, String reason, Throwable cause) {
        if (actor != null) {
            audit.deny(actor, "identity.permission.denied", "admin_route", path, reason, time.now(),
                    com.feige.v2.web.error.TraceIdFilter.of(request));
        }
        throw cause == null ? ErrorCode.ACCESS_DENIED.of(reason) : ErrorCode.ACCESS_DENIED.of(reason, cause);
    }

    /** 拒绝留痕用的主体；未认证时为 null（{@code V2Requests.tenant} 会抛，而这里要先拒再说）。 */
    private static ActiveTenant currentActor(HttpServletRequest request) {
        return V2Principal.from(request).map(V2Principal::tenant).orElse(null);
    }

    /** 原始 URI 是否带百分号转义或段参数——反走私分支的输入，只看未解码的那串。 */
    private static boolean hasEncodedShape(String rawPath) {
        return rawPath != null && (rawPath.indexOf('%') >= 0 || rawPath.indexOf(';') >= 0);
    }

    /** AuditFact 对 reason 有 500 字符硬校验；超限会把拒绝变成校验错，先夹住。 */
    private static String clip(String value) {
        if (value == null) {
            return "";
        }
        return value.length() <= 380 ? value : value.substring(0, 380) + "…";
    }

    /**
     * 路径规范化：取到与 MVC 路由<b>同一个坐标</b>，并折叠混淆形状。
     *
     * <p>步骤：按<b>原始</b>串切 {@code '/'} → 逐段丢弃矩阵参数（第一个 {@code ;} 之后的内容）→
     * 对未解码的段名套用 {@code "."}/{@code ".."}/空段折叠 → 剩下的段名做 UTF-8 百分号解码。
     * 容器侧 {@code PathContainer} 就是"切原始段 → 剥段参数 → 折原始点段 → 拿解码值比模式"，
     * 这四步同序才能保证两边看到的是同一条路径。
     *
     * <p>为什么要解码：Spring MVC 用 {@code PathPatternParser} 找 handler 时比的是<b>解码后且剥掉
     * 段参数</b>的路径段，而 {@code request.getRequestURI()} 是未解码的原始串。坐标不一致时
     * {@code /api/v2/admin/%72oles}（{@code %72}='r'）与 {@code /api/v2/admin/roles;x=1}
     * 都匹配不上注册表（未命中＝细闸放行），而请求照常落到 /admin/roles 的 handler 上——
     * 只有 forum.* 四枚键的版主就能这样读走角色表。规范化到解码坐标后，这类形状命中的
     * 正是它真实目标那条规则。
     *
     * <p>为什么切分必须在解码之前：先解码再切分的话 {@code %2F} 会变成一个新的段边界，
     * 等于让请求方往路径里注入分隔符；按原始串切分时 {@code /api/v2/admin/%2Froles} 仍是一段，
     * 收敛结果是匹配不上任何规则（并由 {@link #resolveScope} 的反走私分支直接拒绝）。
     *
     * <p>Tomcat 通常在连接器层就拒绝了路径穿越和编码分隔符，但防御不能只依赖容器的
     * 默认配置——一个 `ALLOW_DOUBLE_SLASHES=true` 或反向代理的路径重写就能让
     * `/api/v2/admin//roles` 绕过 `/api/v2/admin/roles/**` 的模式匹配。
     * 规范化后合法路径不变、混淆路径收敛到真实目标。
     *
     * @throws IllegalArgumentException 百分号转义畸形，或解码结果不是合法 UTF-8；调用方必须拒绝
     */
    static String canonicalize(String raw) {
        if (raw == null || raw.isEmpty()) {
            return raw;
        }
        String[] segments = raw.split("/", -1);
        java.util.ArrayDeque<String> stack = new java.util.ArrayDeque<>();
        for (String rawSegment : segments) {
            // 段参数在容器侧不进路径匹配：先丢弃第一个 ';' 之后的内容，剩下的才是这一段的名字。
            int matrix = rawSegment.indexOf(';');
            String name = matrix < 0 ? rawSegment : rawSegment.substring(0, matrix);
            // 折叠按"未解码的段名"判定，与容器一致：容器也是对原始 '.'/'..' 做回退的。
            // 若先解码再折，%2E%2E 会被当成真的回退一级，细闸就数出比 MVC 更少的段、
            // 落到一条权限更弱的规则上（正是本方法要避免的坐标错位）。
            if (name.isEmpty() || ".".equals(name)) {
                continue;
            }
            if ("..".equals(name)) {
                if (!stack.isEmpty()) {
                    stack.pollLast();
                }
                continue;
            }
            stack.addLast(decodePercent(name));
        }
        if (stack.isEmpty()) {
            return "/";
        }
        StringBuilder sb = new StringBuilder();
        for (java.util.Iterator<String> it = stack.iterator(); it.hasNext(); ) {
            sb.append('/').append(it.next());
        }
        return sb.toString();
    }

    /**
     * 段内百分号解码（严格 UTF-8）。
     *
     * <p>刻意不用 {@link java.net.URLDecoder}：它按表单语义把 {@code +} 读成空格，而路径段里的
     * {@code +} 是字面量——用错就等于细闸和容器各读出另一条路径。
     */
    private static String decodePercent(String segment) {
        if (segment.indexOf('%') < 0) {
            return segment;
        }
        java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream(segment.length());
        int literalStart = 0;
        for (int index = 0; index < segment.length(); index++) {
            if (segment.charAt(index) != '%') {
                continue;
            }
            if (index + 2 >= segment.length()) {
                throw malformedSegment(segment);
            }
            int high = Character.digit(segment.charAt(index + 1), 16);
            int low = Character.digit(segment.charAt(index + 2), 16);
            if (high < 0 || low < 0) {
                throw malformedSegment(segment);
            }
            appendLiteral(segment, literalStart, index, bytes);
            bytes.write((high << 4) | low);
            index += 2;
            literalStart = index + 1;
        }
        appendLiteral(segment, literalStart, segment.length(), bytes);
        try {
            return java.nio.charset.StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                    .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
                    .decode(java.nio.ByteBuffer.wrap(bytes.toByteArray())).toString();
        } catch (java.nio.charset.CharacterCodingException ex) {
            throw malformedSegment(segment);
        }
    }

    /** 未转义的片段按 UTF-8 落进同一个字节缓冲，这样跨转义拆开的多字节序列也能整体解回来。 */
    private static void appendLiteral(String segment, int from, int to, java.io.ByteArrayOutputStream bytes) {
        if (to > from) {
            bytes.writeBytes(segment.substring(from, to).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
    }

    private static IllegalArgumentException malformedSegment(String segment) {
        return new IllegalArgumentException("路径段百分号编码畸形: " + clip(segment));
    }

    /** 供测试与启动期自检使用：规则表 + 键目录的可见性。 */
    static List<String> registeredRules() {
        return RULES.stream()
                .map(rule -> rule.method() + " " + rule.pattern() + " -> " + String.join(" | ", rule.keys()))
                .toList();
    }

    static java.util.Set<String> registeredKeys() {
        return RULES.stream()
                .flatMap(rule -> rule.keys().stream())
                .collect(java.util.stream.Collectors.toSet());
    }

    /** 包级可见供守恒/覆盖测试复用同一套匹配语义（生产路径只经 {@link #preHandle}）。 */
    static Rule match(String method, String path) {
        for (Rule rule : RULES) {
            if (rule.method() != null && !rule.method().equalsIgnoreCase(method)) {
                continue;
            }
            if (pathMatches(rule.pattern(), path)) {
                return rule;
            }
        }
        return null;
    }

    /** 该操作所需的权限键；null = 注册表未覆盖（交回既有粗闸）。覆盖测试按契约逐条断言非 null。 */
    static String requiredKey(String method, String path) {
        Rule matched = match(method, path);
        return matched == null ? null : matched.keys().getFirst();
    }

    /**
     * Ant 风格匹配（自实现，避免为本闸引入路径匹配器依赖语义漂移）：
     * 结尾 {@code /**} 吞掉分隔符边界（/users/** 同时命中 /users 本身与 /users/a/b），
     * 单个 {@code *} 匹配段内任意、不跨段。
     */
    static boolean pathMatches(String pattern, String path) {
        // 先把通配符换成控制字符占位符（Pattern.quote 不动它们），最后才展开成正则片段——
        // 展开片段里自带的 * . ? 不会再被后续替换误伤，也不用和 \Q\E 引用区纠缠。
        String regex = Pattern.quote(pattern)
                .replace("/**", "\u0001")
                .replace("**", "\u0002")
                .replace("*", "\u0003")
                .replace("\u0001", "\\E(?:/.*)?\\Q")
                .replace("\u0002", "\\E.*\\Q")
                .replace("\u0003", "\\E[^/]+\\Q");
        return path.matches(regex);
    }
}
