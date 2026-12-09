package com.feige.v2.identity.application;

import java.util.List;
import java.util.Arrays;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.feige.v2.contracts.tenant.ActorRole;
import com.feige.v2.contracts.access.BusinessAction;

/**
 * 管理端权限点目录（V72，代码即事实源）。
 *
 * <p>三条设计决定：
 * <ol>
 *   <li>目录是静态常量而不是表：键集合必须随代码里的功能一起评审、一起上线——
 *       "先加键再加功能"会让键名与实现对不上；键一经发布即对外契约，只允许追加、不得改名；</li>
 *   <li>内置角色的权限集也在这里：{@code ActorRole} 是令牌里的既定事实，内置角色不落库、
 *       不可改——要更细的控制就走自定义角色（{@code admin_role}），不在内置角色上开例外；</li>
 *   <li>分组（权限集）与侧边栏菜单分组同语义：授权的人按"他能看见哪些菜单"来理解权限，
 *       目录结构必须跟得上导航结构，否则勾选界面就是一锅无意义的键名。</li>
 * </ol>
 */
public final class AdminPermissionCatalog {

    public static final String ERRAND_REFUND = "errand.funds.refund";
    public static final String ERRAND_CANCEL = "errand.funds.cancel";
    public static final String ERRAND_COMPLETE = "errand.funds.complete";
    public static final String ERRAND_RETRY_EARNINGS = "errand.funds.retry-earnings";
    public static final String ERRAND_RESOLVE_DISPUTE = "errand.funds.resolve-dispute";
    public static final String ERRAND_RIDER_DEFAULT = "errand.funds.rider-default";
    public static final String ERRAND_CONTACT = "errand.sensitive.contact";
    public static final String ERRAND_FULFILLMENT = "errand.sensitive.fulfillment";
    public static final String ERRAND_EVIDENCE = "errand.sensitive.evidence";
    public static final String ERRAND_LOCATION = "errand.sensitive.location";
    public static final String ERRAND_RECEIPT_STATUS = "errand.sensitive.receipt-status";
    public static final String ERRAND_RECEIPT_RESET = "errand.sensitive.receipt-reset";
    public static final String ERRAND_RIDER_DOCUMENTS = "errand.sensitive.rider-documents";

    /** 单个权限点：key 是稳定键，label 是默认展示文案（客户端可按键做本地化）。 */
    public record Option(String key, String label) {

        public Option {
            if (key == null || key.isBlank()) {
                throw new IllegalArgumentException("权限键不得为空");
            }
            if (label == null || label.isBlank()) {
                throw new IllegalArgumentException("权限文案不得为空");
            }
        }
    }

    /** 权限集：一组同业务域的权限点（与侧边栏菜单分组同语义）。 */
    public record Group(String key, String label, List<Option> items) {

        public Group {
            if (key == null || key.isBlank()) {
                throw new IllegalArgumentException("权限集键不得为空");
            }
            if (label == null || label.isBlank()) {
                throw new IllegalArgumentException("权限集文案不得为空");
            }
            items = List.copyOf(items);
        }
    }

    // ------------------------------------------------------------------ 权限集（与菜单分组同序）

    public static final Group GROUP_OVERVIEW = new Group("overview", "运营概况", List.of(
            new Option("overview.read", "运营概况与数据看板")));

    public static final Group GROUP_MONITOR = new Group("monitor", "监控与审计", List.of(
            new Option("monitor.audit", "操作审计"),
            new Option("monitor.exports", "数据导出")));
    // 刻意没有 monitor.security：账号安全页（本人会话/改密/密保登记）是**自助能力**，
    // 任何登录账号都需要它（尤其被限制的账号要能自助登记密保找回），
    // 不作为可分配的权限点存在——RBAC 管的是"管别人的事"，不管"管自己的事"。

    /**
     * 安全中心（V86/V88/V91）：登录审计、安全策略与 admin IP 白名单。
     *
     * <p>三枚键同属"安全"但授权面不同：
     * <ul>
     *   <li>{@code security.login-logs}：读取登录审计（含明文登录名/设备指纹等 PII）。校级管理员按本校视图
     *       可读；版主/财务与登录安全无关，不授予。</li>
     *   <li>{@code security.policy} / {@code security.ip-whitelist}：写的是 <b>平台级 GLOBAL 配置</b>
     *       （V88 迁移明确不分学校，改一条影响所有租户），只授予平台管理员——校级管理员即使进了管理端
     *       也不能改全平台登录锁定/密码策略或管理后台 IP 白名单。</li>
     * </ul>
     */
    public static final Group GROUP_SECURITY = new Group("security", "安全中心", List.of(
            new Option("security.login-logs", "登录安全审计（本校视图）"),
            new Option("security.policy", "安全策略（平台级）"),
            new Option("security.ip-whitelist", "管理后台 IP 白名单（平台级）")));

    public static final Group GROUP_FORUM = new Group("forum", "论坛社区", List.of(
            new Option("forum.contents", "内容审核"),
            new Option("forum.reports", "举报裁决"),
            new Option("forum.appeals", "申诉裁决"),
            new Option("forum.topics", "话题管理"),
            new Option("forum.boards", "板块管理"),
            new Option("forum.sensitive-words", "敏感词库"),
            new Option("forum.settings", "论坛设置中心")));

    public static final Group GROUP_ERRAND = new Group("errand", "跑腿配送", List.of(
            new Option("errand.riders", "骑手列表"),
            new Option("errand.orders", "跑腿工作台（订单/处置/救援队列/风险申诉）"),
            new Option(ERRAND_REFUND, "跑腿退款"),
            new Option(ERRAND_CANCEL, "取消已付款跑腿订单"),
            new Option(ERRAND_COMPLETE, "强制完结跑腿订单"),
            new Option(ERRAND_RETRY_EARNINGS, "重投骑手收益结算"),
            new Option(ERRAND_RESOLVE_DISPUTE, "裁决跑腿争议"),
            new Option(ERRAND_RIDER_DEFAULT, "判定骑手违约"),
            new Option(ERRAND_CONTACT, "查看跑腿联系方式"),
            new Option(ERRAND_FULFILLMENT, "查看跑腿地址与履约备注"),
            new Option(ERRAND_EVIDENCE, "查看跑腿交付证据"),
            new Option(ERRAND_LOCATION, "查看跑腿定位"),
            new Option(ERRAND_RECEIPT_STATUS, "查看收货码状态"),
            new Option(ERRAND_RECEIPT_RESET, "重置收货码"),
            new Option(ERRAND_RIDER_DOCUMENTS, "查看骑手证件"),
            new Option("errand.settings", "跑腿配置中心")));

    public static final Group GROUP_SECONDHAND = new Group("secondhand", "二手闲置", List.of(
            new Option("secondhand.review", "商品审核"),
            new Option("secondhand.profile", "用户档案"),
            new Option("secondhand.settings", "交易设置"),
            new Option("secondhand.retention.approve", "匿名历史内容软删除策略审批"),
            new Option("secondhand.retention.audit", "匿名历史内容处置审计查询"),
            new Option("secondhand.fees", "二手佣金对账（只读）"),
            new Option("secondhand.complaints", "二手渠道投诉登记与跟进")));

    public static final Group GROUP_TRADE = new Group("trade", "交易与订单", List.of(
            new Option("trade.orders", "订单管理"),
            new Option("trade.ratings", "评价申诉"),
            new Option("finance.withdrawals", "提现队列与裁决"),
            // 资金流水（本校全账本分录：入款/出款/冻结/红冲）：只读，单列一枚键——
            // 能看订单列表的人不一定能看全账本，与提现裁决同组不同权。
            new Option("finance.ledger", "资金流水（本校入款出款全量分录，只读）"),
            new Option("finance.statement.manage", "维护本校商户账单日历")));

    public static final Group GROUP_USERS = new Group("users", "用户与认证", List.of(
            new Option("users.read", "用户管理（查看/档案）"),
            new Option("users.act", "用户处置（封禁/重置凭据/吊销会话）"),
            // 私信治理（2026-10-24）：查看指定用户的会话列表与聊天正文，PII 高敏读——
            // 单列一枚键，不搭 users.read 的车（能看名单的人不一定能看聊天内容）。
            new Option("users.dm-view", "按举报或客服工单授权查看单条私信证据（理由必填）"),
            new Option("verifications.review", "学生认证审核"),
            new Option("access.policy", "学校访问策略"),
            new Option("roles.read", "角色与权限查看"),
            new Option("roles.manage", "角色管理（创建/修改/删除）"),
            new Option("roles.assign", "给账号分配角色"),
            new Option("users.sanctions.read", "校级个人处分与案件信息查看"),
            new Option("users.sanctions.manage", "校级个人处分建单与解除")));

    /** 处分写权按当前已接通的每个稳定 BusinessAction 单独分配。 */
    public static final Group GROUP_SANCTIONS = new Group("user-sanctions", "个人处分动作专项写权",
            Arrays.stream(BusinessAction.values())
                    .filter(action -> action.wiring == BusinessAction.Wiring.CONFIGURABLE)
                    .map(action -> new Option("users.sanction." + action.key, action.label + "处分"))
                    .toList());

    public static final Group GROUP_MINIAPP = new Group("miniapp", "小程序运营", List.of(
            new Option("miniapp.editor", "页面装修编辑器与发布"),
            // P1-06：miniapp.pages 只代表"可读页面列表"（拦截器 GET /admin/pages 的 alt key），
            // 发布/详情/修订均需 miniapp.editor；不再作为"页面发布岗"独立授权。
            new Option("miniapp.pages", "页面列表只读（发布需页面装修编辑器权限）"),
            new Option("miniapp.announcements", "公告管理"),
            new Option("miniapp.activities", "活动管理"),
            new Option("miniapp.courses", "课程管理"),
            new Option("miniapp.ad-slots", "广告位投放管理"),
            new Option("miniapp.nav", "底部导航配置"),
            // 协议/政策文档（V109）：用户协议/隐私政策/骑手服务协议/会员协议的改写与发布下线。
            // 表是 GLOBAL（所有学校共享同一份），但发布走 operation_audit 留痕，校级管理员可起草
            // 与提议，平台管理员按审计行核对后正式发布——键与 nav 同组不同权。
            new Option("miniapp.agreements", "协议与政策文档（用户协议/隐私政策/骑手协议/会员协议）"),
            // 协议表是 GLOBAL：校级可起草/编辑，正式发布与下线收归平台管理员（改一条影响所有学校）。
            new Option("miniapp.agreements.publish", "协议正式发布/下线（平台级）"),
            new Option("miniapp.notifications", "通知渠道配置（微信模板 ID/路由/订阅与服务号开关）")));

    /**
     * 媒体审核单列一组，不挂在 forum 下面。
     *
     * <p>理由是使用方跨域：内容封面/配图、跑腿取货与送达证据、二手商品图、课表资料、页面装修素材
     * 全走同一张待审队列与同一套决策。挂在 forum 下会让"能审商品图的人"必须同时被授内容审核权，
     * 而这两件事的操作者常常不是同一批人（版主管文字、商品审核员管图片）。反过来挂 secondhand
     * 也一样错——它同样被跑腿证据用。
     */
    public static final Group GROUP_MEDIA = new Group("media", "媒体审核", List.of(
            new Option("media.review", "媒体审核台（待审队列与决策）")));

    public static final Group GROUP_SERVICE = new Group("service", "客服与反馈", List.of(
            new Option("feedback.manage", "反馈工单"),
            // 平台客服联系方式（V137）：微信客服二维码（媒体对象）+ 客服公告，GLOBAL 单行——
            // 改一条影响全部学校的 C 端引导面，单列一枚键，不搭 feedback.manage 的车。
            new Option("contact.manage", "平台客服联系方式（微信客服二维码/公告）")));

    /**
     * 增长与积分（V135 起）：积分商城目录与兑换核销分两枚键——
     * 能配"多少分换什么"的人不一定是在柜台发货的人，核销/撤销单独可指派给门店同学。
     */
    public static final Group GROUP_GROWTH = new Group("growth", "增长与积分", List.of(
            new Option("growth.rewards", "积分商城目录（新建/改价/上下架）"),
            new Option("growth.redemptions", "积分兑换核销与撤销")));

    public static final Group GROUP_AI = new Group("ai", "AI 能力", List.of(
            new Option("ai.use", "AI 助手")));

    public static final Group GROUP_SETTINGS = new Group("settings", "系统设置", List.of(
            new Option("settings.payment", "支付渠道配置（状态查看）"),
            // V119 凭据保险柜：保存/启停是平台级资金面动作（改的是全部学校的收单通道），
            // 只授予平台管理员——校级管理员可见状态但不可改。
            new Option("settings.payment.manage", "支付渠道凭据保存与启停（平台级）")));

    /** 固定目录（顺序稳定）。 */
    private static final List<Group> CATALOG = List.of(
            GROUP_OVERVIEW, GROUP_FORUM, GROUP_ERRAND, GROUP_SECONDHAND, GROUP_TRADE,
            GROUP_USERS, GROUP_SANCTIONS, GROUP_MINIAPP, GROUP_MEDIA, GROUP_SERVICE, GROUP_GROWTH, GROUP_AI, GROUP_MONITOR,
            GROUP_SECURITY, GROUP_SETTINGS);

    /** 全部权限键 → 目录项（判"键在不在目录里"的唯一依据）。 */
    private static final Map<String, Option> INDEX = CATALOG.stream()
            .flatMap(group -> group.items().stream())
            .collect(Collectors.toMap(Option::key, Function.identity()));

    // ------------------------------------------------------------------ 内置角色固定权限集

    /** 平台管理员：全部权限点（跨校语义由既有租户判定管，这里只管功能面）。 */
    private static final Set<String> PLATFORM_ADMIN_KEYS = Set.copyOf(INDEX.keySet());

    /**
     * 校级管理员：功能面全量（本校范围由既有租户判定管），但**全局安全配置除外**：
     * {@code security_policy} / {@code admin_ip_whitelist} 在 V88 里登记为 GLOBAL，
     * 改一条影响所有学校，只属于平台管理员；登录审计按本校视图可读，键保留。
     */
    private static final Set<String> SCHOOL_ADMIN_KEYS = INDEX.keySet().stream()
            .filter(key -> !Set.of("security.policy", "security.ip-whitelist",
                    // 支付渠道凭据/启停影响全部学校的收单资金面，校级管理员不持有。
                    "settings.payment.manage",
                    // 全局协议正式发布/下线影响所有学校，校级只保留起草与编辑。
                    "miniapp.agreements.publish",
                    // 论坛设置中心写的是 forum_setting 的单行（SINGLETON_ID=1，V52 建表无 tenant_id），
                    // 一次保存改的是全部学校的 12 枚总开关（含提现/登录/发帖/接单），
                    // 与上面的全局安全配置同级，只属于平台管理员（W3-F-P1-001）。
                    "forum.settings").contains(key))
            .collect(Collectors.toUnmodifiableSet());

    /** 内容版主：论坛社区的功能面（申诉裁决与举报裁决同属治理链，W2-I-P1-002）。 */
    private static final Set<String> MODERATOR_KEYS = Set.of(
            "forum.contents", "forum.reports", "forum.appeals", "forum.topics", "forum.boards");

    /** 财务运营：订单、资金流水、提现裁决、导出与概况读取。 */
    private static final Set<String> FINANCE_OPERATOR_KEYS = Set.of(
            "overview.read", "trade.orders", "finance.ledger", "finance.withdrawals", "monitor.exports",
            ERRAND_REFUND, ERRAND_CANCEL, ERRAND_COMPLETE, ERRAND_RETRY_EARNINGS, ERRAND_RESOLVE_DISPUTE,
            ERRAND_RIDER_DEFAULT);

    private AdminPermissionCatalog() {
    }

    public static List<Group> catalog() {
        return CATALOG;
    }

    /** 键在目录里才返回目录项；自定义角色的键必须全部落在目录内。 */
    public static Option findByKey(String key) {
        return INDEX.get(key);
    }

    public static boolean isKnownKey(String key) {
        return INDEX.containsKey(key);
    }

    /** 内置角色的固定权限集；非管理角色（STUDENT 等）为空集。 */
    public static Set<String> builtInKeys(ActorRole role) {
        return switch (role) {
            case PLATFORM_ADMIN -> PLATFORM_ADMIN_KEYS;
            case SCHOOL_ADMIN -> SCHOOL_ADMIN_KEYS;
            case MODERATOR -> MODERATOR_KEYS;
            case FINANCE_OPERATOR -> FINANCE_OPERATOR_KEYS;
            default -> Set.of();
        };
    }

    /** 归一化提交的键集合：trim + 小写，去重保持顺序。 */
    public static List<String> normalizeKeys(List<String> keys) {
        return keys.stream()
                .filter(key -> key != null && !key.isBlank())
                .map(key -> key.trim().toLowerCase(Locale.ROOT))
                .distinct()
                .toList();
    }
}
