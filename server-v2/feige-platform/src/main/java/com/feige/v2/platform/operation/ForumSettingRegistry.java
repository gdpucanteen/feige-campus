package com.feige.v2.platform.operation;

import java.time.Duration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 论坛设置注册表（论坛执行计划 B5 / B7-2）：每个可变点一条声明——键、类型、默认值、
 * 取值域、是否下发客户端、用途说明。单一事实源：装配层从 {@link #DEFAULTS} 构造参数对象，
 * 设置中心 UI 从 {@link #ENTRIES} 渲染表单，client 端点按 {@code client()} 下发小程序。
 *
 * <p>设计取舍（v1）：registry 做成常量类而不是 YAML——content/social 的 pom 只有
 * kernel+contracts（"领域/应用层零框架"门禁），YAML 解析器要么进 platform 依赖要么
 * 跨模块复制；键集合的编译期安全（改名即编译错）比运维可读性更值钱，YAML 化留给
 * 需要热加载的那一天。支持 int 与 string 两种类型：string 用于 CSV 档位/模板等，
 * validated 按声明类型校验，解析统一归一为 String（下游按用途自行转换）。
 */
public final class ForumSettingRegistry {

    /** @param client true = 随 GET /api/v2/forum-settings/client 下发小程序（无敏感值） */
    public record Entry(String key, String type, Object defaultValue, Number min, Number max,
                        boolean client, String description) {
    }

    public static final String SOCIAL_COMMENT_PAGE_SIZE = "social.commentPageSize";
    public static final String SOCIAL_REPLY_PAGE_SIZE = "social.replyPageSize";
    public static final String SOCIAL_REPORT_FOLD_THRESHOLD = "social.reportFoldThreshold";
    public static final String SOCIAL_REVOKE_WINDOW_MINUTES = "social.revokeWindowMinutes";
    public static final String SOCIAL_UNDELIVERED_FLUSH_BATCH = "social.undeliveredFlushBatch";
    public static final String SOCIAL_MAX_FOLDERS_PER_USER = "social.maxFoldersPerUser";
    /**
     * 评论/楼中楼发表冷却（秒，2026-10-24 防注水）：同一用户两次发表的最小间隔。
     * 0 = 不限制。计算含已删行——删评不能洗掉冷却计时。
     */
    public static final String SOCIAL_COMMENT_INTERVAL_SECONDS = "social.commentIntervalSeconds";
    /** 每人每日（UTC 日）评论+回复总量上限（含已删/被折叠行）；0 = 不限制。 */
    public static final String SOCIAL_COMMENT_DAILY_LIMIT = "social.commentDailyLimit";
    /**
     * 评论机审开关（0/1）：发表评论/回复前先过本地敏感词（词表恒可执行）；
     * 命中即拒（COMMENT_REJECTED），不落库。0 = 关闭（治理走举报/人工）。
     */
    public static final String SOCIAL_COMMENT_MACHINE_REVIEW_ENABLED = "social.commentMachineReviewEnabled";
    /**
     * 发帖微信机审开关（0/1）：关 = 跳过微信 msg_sec_check（本地敏感词仍生效、命中照转人工）；
     * 开 = 微信未配置时显式降级进人工队列（V69 语义不变）。
     */
    public static final String CONTENT_MACHINE_REVIEW_ENABLED = "content.machineReviewEnabled";
    /**
     * 媒体图片机审开关（0/1，CP-04）：上传受理点对 ≤1M 图片调微信 imgSecCheck 同步机审——
     * PASS 自动过审（审核队列留 CLOSED 痕），RISKY/ERROR 照旧进人工队列。
     * 0 = 管理员显式关闭微信机审（送审媒体全部进人工队列，与 content.machineReviewEnabled 同语义）。
     * 视频/PDF 与 >1M 大图不受开关影响：同步通道能力边界，一律显式降级进人工队列
     * （异步 mediaCheckAsync 需回调契约端点，本期禁入）。
     */
    public static final String MEDIA_MACHINE_REVIEW_ENABLED = "media.machineReviewEnabled";
    public static final String REACTION_PUBLIC_KINDS = "reaction.publicKinds";
    public static final String REACTION_PRIMARY_KIND = "reaction.primaryKind";

    /**
     * Feed 推荐模式（int 档位，默认 1=ON）。之所以用 int 而非字符串枚举：admin 通用设置端点
     * {@code PUT /admin/forum/settings} 的 overrides 契约只承载 Number（不改 openapi），
     * 字符串枚举无法经该端点落库。语义档：0=OFF（纯时间线，关闭个性化叠加），
     * 1=ON（时间线+个性化叠加位，默认），2=COLD_START（新账号无信号回退热门流）。
     */
    public static final String FEED_RECOMMEND_MODE = "feed.recommendMode";
    public static final int FEED_RECOMMEND_MODE_OFF = 0;
    public static final int FEED_RECOMMEND_MODE_ON = 1;
    public static final int FEED_RECOMMEND_MODE_COLD_START = 2;

    /**
     * 通知中心顶部类目入口版式（2026-11-22）：0=横滚胶囊（旧版），1=4×2 图标宫格（默认），
     * 2=2×4 横向卡片，3=5×2 图标 Dock。仅影响展示，不改变类目值域与筛选语义；
     * 小程序拉取失败回退 1（宫格），不会把用户打回旧版横滚。
     */
    public static final String NOTIFICATIONS_LAYOUT_MODE = "notifications.layoutMode";

    /**
     * 个人中心（"我的"页）功能入口版式（2026-11-22）：0=旧单列列表，1=分组 4 列图标宫格（默认），
     * 2=分组 2 列横向卡片，3=分组 5 列图标 Dock，4=分组 3 列彩色图标卡，5=分组 2 列拼图 Bento，
     * 6=分组玻璃面板。只影响展示，不改变入口集合与目标页；小程序拉取失败回退 1（分组宫格）。
     */
    public static final String PROFILE_MENU_LAYOUT_MODE = "profile.menuLayout";
    /**
     * “我的”页功能入口编排（2026-11-22）：JSON 数组，每项 {key, group, label, path}。
     * 空串 = 使用小程序内置 23 项默认菜单；非空必须是结构合法的完整配置（唯一 key、4 个分组、
     * 站内路径），否则 400——不能把半截 JSON 存进去让小程序静默少渲染入口。
     */
    public static final String PROFILE_MENU_ITEMS = "profile.menuItems";
    private static final JsonMapper MAPPER = new JsonMapper();
    private static final Pattern PROFILE_MENU_KEY = Pattern.compile("^[a-z0-9][a-z0-9-]{0,39}$");
    private static final Set<String> PROFILE_MENU_GROUPS = Set.of("trade", "errand", "content", "account");
    private static final int PROFILE_MENU_MAX_ITEMS = 60;
    private static final int PROFILE_MENU_MAX_LABEL = 24;
    private static final int PROFILE_MENU_MAX_PATH = 256;

    // ------------------------------------------------------------------ 功能总开关（2026-10-28 backlog 补齐）
    // 全部 int 0/1、默认 1=开（不破坏既有行为）。0=管理员显式关闭该能力，对应命令路径在事务/落库
    // 之前如实拒绝（非静默）。经装配层 Supplier/BooleanSupplier 每次请求热读，admin 保存即生效。
    /** 注册开关：0=关闭新用户自注册（register 命令路径如实拒绝）。 */
    public static final String IDENTITY_REGISTRATION_ENABLED = "identity.registrationEnabled";
    /** 登录开关（停服维护）：0=拒绝所有登录并提示"系统维护中"（既有安全校验不绕过）。 */
    public static final String IDENTITY_LOGIN_ENABLED = "identity.loginEnabled";
    /** 发帖开关：0=关闭内容发布（publish/repost 命令路径如实拒绝）。 */
    public static final String CONTENT_POSTING_ENABLED = "content.postingEnabled";
    /** 评论开关：0=关闭评论/回复发表（区别于机审/冷却）。 */
    public static final String SOCIAL_COMMENTING_ENABLED = "social.commentingEnabled";
    /** 匿名发布开关（匿名功能 V138）：0=拒绝匿名发帖/匿名评论（写路径在落库前如实拒绝；存量匿名内容展示不受影响）。 */
    public static final String CONTENT_ANONYMOUS_POSTING_ENABLED = "content.anonymousPostingEnabled";
    /** 私信/IM 总开关：0=关闭会话发起与消息发送。 */
    public static final String SOCIAL_DM_ENABLED = "social.dmEnabled";
    /** 签到/积分开关：0=关闭每日签到（growth.signIn 命令路径如实拒绝）。 */
    public static final String REWARD_CHECKIN_ENABLED = "reward.checkinEnabled";
    /** 二手发布开关：0=关闭二手商品发布。 */
    public static final String COMMERCE_SECONDHAND_PUBLISH_ENABLED = "commerce.secondhandPublishEnabled";
    /** 二手下单开关：0=关闭二手下单（placeOrder 命令路径如实拒绝）。 */
    public static final String COMMERCE_SECONDHAND_ORDER_ENABLED = "commerce.secondhandOrderEnabled";
    /** 跑腿发布开关：0=关闭跑腿任务发布。 */
    public static final String ERRAND_PUBLISH_ENABLED = "errand.publishEnabled";
    /** 跑腿接单开关：0=关闭骑手接单（accept 命令路径如实拒绝）。 */
    public static final String ERRAND_ACCEPT_ENABLED = "errand.acceptEnabled";
    /**
     * 提现开关：0=拒绝提现申请，在冻结/落账之前拒绝，不冻结资金、不改账。
     *
     * <p><b>默认方向是"开"</b>：注册表缺省值为 1，且 {@code ForumSettingsService.current()} 在
     * {@code forum_setting} 没有行时回落注册表缺省值（V52 建表不插种子行）——"新库 + 没人手动关"
     * 等于提现开着。原注释写"fail-closed"与实现相反（W2-T-P1-002）。若要真的 fail-closed，
     * 必须同日处理已有部署的"无行"状态，否则等于上线即停提现，故本轮只纠正注释、不翻缺省。
     */
    public static final String MONEY_WITHDRAWAL_ENABLED = "money.withdrawalEnabled";
    /**
     * 出款受理后的对账超时窗（分钟，LED-02）：渠道异步受理（ACCEPTED_ASYNC）提现后等待到账
     * 终态的最长时间，超时由 durable job（RECONCILE_PAYOUT）判 FAILED 并解冻转人工。
     * 默认 120；下限 5 防止把在途渠道打款提前判死，上限 10080（7 天）防止冻结额无限悬置。
     */
    public static final String MONEY_PAYOUT_RECONCILE_TIMEOUT_MINUTES = "money.payoutReconcileTimeoutMinutes";
    /**
     * 单笔提现最低金额（分，CNY）：0=不限制。服务端在冻结分录/登记结算单/幂等占有之前校验，
     * 低于门槛如实拒绝——不冻结资金、不改账。默认 100（¥1），与小程序与契约口径一致；
     * C 端文案目前仍是本地写死，改键后需同步小程序提示（下发属后续）。
     */
    public static final String MONEY_WITHDRAWAL_MIN_AMOUNT_MINOR = "money.withdrawalMinAmountMinor";
    /**
     * 审批中心双人复核金额门槛（分，CNY）：带金额的强操作申请达到该门槛需两人复核，0=任何金额都双人。
     * 分级在申请创建时定格进审批单（requiredApprovals 列），调门槛只对之后创建的单生效，不回改在途单。
     * 默认 100000（¥1000）；改动即生效，无需重启。
     */
    public static final String MONEY_DUAL_APPROVAL_THRESHOLD_MINOR = "money.dualApprovalThresholdMinor";
    /** 签到积分基础分（连续第 1 天得分，0=不发分）。默认 3。 */
    public static final String GROWTH_SIGN_IN_BASE_POINTS = "growth.signInBasePoints";
    /** 签到积分连续递增封顶。默认 10。 */
    public static final String GROWTH_SIGN_IN_MAX_POINTS = "growth.signInMaxPoints";
    /** 发帖积分单日封顶（0=当日不发分，合法防刷档）。默认 5。 */
    public static final String GROWTH_UGC_POST_DAILY_CAP = "growth.ugcPostDailyCap";
    /** 评论积分单日封顶。默认 10。 */
    public static final String GROWTH_UGC_COMMENT_DAILY_CAP = "growth.ugcCommentDailyCap";
    /** 点赞给出积分单日封顶。默认 20。 */
    public static final String GROWTH_UGC_LIKE_GIVEN_DAILY_CAP = "growth.ugcLikeGivenDailyCap";
    /** 被点赞积分单日封顶。默认 20。 */
    public static final String GROWTH_UGC_LIKE_RECEIVED_DAILY_CAP = "growth.ugcLikeReceivedDailyCap";
    /** 二手商品留言发言冷却（秒）：0=不限制。默认 30。 */
    public static final String COMMERCE_SECONDHAND_COMMENT_COOLDOWN_SECONDS = "commerce.secondhandCommentCooldownSeconds";
    /** 二手商品留言每日上限（UTC 自然日，含已删行）：0=不限制。默认 50。 */
    public static final String COMMERCE_SECONDHAND_COMMENT_DAILY_LIMIT = "commerce.secondhandCommentDailyLimit";
    /**
     * 发帖人工审核 SLA（小时）：进入 UNDER_REVIEW 时按该时长固化 review_due_at，超时计入
     * 审核队列"已超时"口径。调键只影响之后送审的内容，不回改在途件。默认 4（1~168）。
     */
    public static final String CONTENT_REVIEW_SLA_HOURS = "content.reviewSlaHours";

    // ------------------------------------------------------------------ 撮合模式下的交易规则
    // 纯撮合没有"平台担保 → 放款"这条链，订单推进只能靠双方动作 + 超时规则，
    // 所以下面这组键就是撮合模式的"结算规则"：谁确认、多久自动过、多久自动关。
    // 全部热读，改键即生效（对之后发生的动作生效，不改已在途超时计时）。

    /**
     * 待支付订单关闭时限（分钟，V184）：下单起算，超时关闭并释放商品在售位。
     * 下界 5 分钟——0 会让未付款单永久占住商品；要彻底不自动关单只能停用扫描任务。默认 30。
     */
    public static final String COMMERCE_TRADE_PAYMENT_WINDOW_MINUTES = "commerce.trade.paymentWindowMinutes";
    /**
     * 卖家发货时限（小时）：下单/买家声明已付款后起算，超时由扫描任务关闭订单并记违约。
     * 0=不自动关闭。默认 72。
     */
    public static final String COMMERCE_TRADE_SHIP_DEADLINE_HOURS = "commerce.trade.shipDeadlineHours";
    /**
     * 退款申请自动通过时限（分钟，V187）：买家申请退款后起算，卖家既不驳回也不处理，超时由扫描任务自动通过并退款。
     * 0=不自动通过（只能卖家自己处理）。默认 120（2 小时，给卖家留处理时间；owner 2026-11-14 拍板）。
     *
     * <p>拆分说明：以前这枚窗口和"结算命令重投间隔"共用 {@code CommercePolicy.settlementRetryDelay}（都是 10 分钟），
     * 改一个会同时改两个节点。现在退款窗口独立成键，重投间隔仍是启动期常量（技术节拍，不该由运营调）。
     * 只作用于**未发货**订单——已发货走不通直接退款，只能提仲裁。
     */
    public static final String COMMERCE_TRADE_REFUND_APPROVE_WINDOW_MINUTES = "commerce.trade.refundApproveWindowMinutes";
    /**
     * 买家自动确认收货（小时）：卖家标记发货后起算，买家未确认则自动视为收货。
     * 0=不自动（订单只能人工/仲裁推进）。默认 240（10 天，对齐行业主流；owner 2026-11-14 拍板）。
     */
    public static final String COMMERCE_TRADE_BUYER_AUTO_CONFIRM_HOURS = "commerce.trade.buyerAutoConfirmHours";
    /**
     * 二手评价窗口（天，2026-11-14 owner："二手评价窗口，这个增加吧"）：订单完结（COMPLETED）后起算，
     * 超过窗口再提交评价由端点拒绝。0=不设限（完结后随时可评）。默认 15。
     *
     * <p>唯一一枚"0 表示放开"的时限键：评价是买家的正向动作，写死截止只会把"忘了评"变成永久不能评。
     * 窗口只作用提交端，不回溯过滤历史评价。
     */
    public static final String COMMERCE_TRADE_RATING_WINDOW_DAYS = "commerce.trade.ratingWindowDays";
    /**
     * 表态档位值域（B7-2）：与 social 侧 {@code ReactionKind} 的公开计数档位同域。
     * platform 不反向依赖 social，这里登记镜像真源——两边增删档位必须同步改，否则
     * 管理端保存会在这里被 400 拦下（宁拦勿错）。
     */
    public static final List<String> REACTION_KIND_DOMAIN = List.of("LIKE", "AGREE", "INSIGHTFUL", "FUNNY", "SAD");
    public static final String CONTENT_DEFAULT_PAGE_SIZE = "content.defaultPageSize";
    public static final String CONTENT_MAX_PAGE_SIZE = "content.maxPageSize";
    public static final String CONTENT_CACHE_TTL_MINUTES = "content.cacheTtlMinutes";
    public static final String CONTENT_LIST_CACHE_TTL_MINUTES = "content.listCacheTtlMinutes";
    public static final String CONTENT_SEARCH_EXCERPT_CODE_POINTS = "content.searchExcerptCodePoints";
    public static final String CONTENT_DEFAULT_SHARE_TTL_DAYS = "content.defaultShareTtlDays";
    public static final String CONTENT_COMMENT_PAGE_SIZE = "content.commentPageSize";

    public static final List<Entry> ENTRIES = List.of(
            new Entry(SOCIAL_COMMENT_PAGE_SIZE, "int", 20, 1, 100, false, "顶层评论列表默认页大小"),
            new Entry(SOCIAL_REPLY_PAGE_SIZE, "int", 10, 1, 100, false, "楼中楼回复列表默认页大小"),
            new Entry(SOCIAL_REPORT_FOLD_THRESHOLD, "int", 5, 3, 50, false,
                    "触发自动折叠的去重举报人数（下限 3：防小团伙刷票）"),
            new Entry(SOCIAL_REVOKE_WINDOW_MINUTES, "int", 2, 1, 60, false, "私信可撤回窗口（分钟）"),
            new Entry(SOCIAL_UNDELIVERED_FLUSH_BATCH, "int", 50, 1, 500, false, "离线补发单批条数"),
            new Entry(SOCIAL_MAX_FOLDERS_PER_USER, "int", 20, 1, 100, false, "每人收藏夹数量上限"),
            new Entry(SOCIAL_COMMENT_INTERVAL_SECONDS, "int", 10, 0, 600, false,
                    "同一用户两次发表评论/回复的最小间隔（秒，0=不限制；含已删行，删评不重置冷却）"),
            new Entry(SOCIAL_COMMENT_DAILY_LIMIT, "int", 200, 0, 2000, false,
                    "同一用户每日（UTC 日）评论+回复总量上限（0=不限制；含已删/被折叠行）"),
            new Entry(SOCIAL_COMMENT_MACHINE_REVIEW_ENABLED, "int", 1, 0, 1, false,
                    "评论/回复发表前是否先过本地敏感词机审（1=开，命中即拒；0=关，治理走举报/人工）"),
            new Entry(CONTENT_MACHINE_REVIEW_ENABLED, "int", 1, 0, 1, false,
                    "发帖微信机审开关（1=开，未配置时显式降级进人工队列；0=关，本地敏感词仍生效）"),
            new Entry(MEDIA_MACHINE_REVIEW_ENABLED, "int", 1, 0, 1, false,
                    "媒体图片机审开关（1=≤1M 图片上传时同步机审，PASS 自动过审；0=关，送审媒体全部进人工队列；"
                            + "视频与超限大图一律进人工）"),
            new Entry(REACTION_PUBLIC_KINDS, "string", "LIKE,AGREE,INSIGHTFUL,FUNNY,SAD", null, null, true,
                    "表态面板可见的档位（CSV，逗号分隔 ReactionKind 名）"),
            new Entry(REACTION_PRIMARY_KIND, "string", "LIKE", null, null, true,
                    "表态主按钮档位（tap = 此档，长按弹面板选其余档）"),
            new Entry(FEED_RECOMMEND_MODE, "int", 1, 0, 2, true,
                    "Feed 推荐模式（0=OFF 纯时间线；1=ON 个性化/时间线叠加，默认；"
                            + "2=COLD_START 新账号无信号回退热门流）"),
            new Entry(NOTIFICATIONS_LAYOUT_MODE, "int", 1, 0, 3, true,
                    "通知中心类目入口版式（0=横滚胶囊；1=4×2 图标宫格，默认；2=2×4 横向卡片；3=5×2 图标 Dock）"),
            new Entry(PROFILE_MENU_LAYOUT_MODE, "int", 1, 0, 6, true,
                    "个人中心功能入口版式（0=单列列表；1=分组 4 列图标宫格，默认；2=分组 2 列横向卡片；"
                            + "3=分组 5 列图标 Dock；4=分组 3 列彩色图标卡；5=分组 2 列拼图 Bento；6=分组玻璃面板）"),
            new Entry(PROFILE_MENU_ITEMS, "string", "", null, null, true,
                    "个人中心功能入口编排（JSON 数组：key/group/label/path；空串=内置 23 项默认；"
                            + "后台低代码编辑器可拖拽排序、改文案、改目标页）"),
            new Entry(IDENTITY_REGISTRATION_ENABLED, "int", 1, 0, 1, false,
                    "新用户自注册开关（1=允许，默认；0=关闭注册，注册请求如实拒绝）"),
            new Entry(IDENTITY_LOGIN_ENABLED, "int", 1, 0, 1, false,
                    "登录/停服维护开关（1=允许登录，默认；0=拒绝登录并提示系统维护中，安全校验不绕过）"),
            new Entry(CONTENT_POSTING_ENABLED, "int", 1, 0, 1, false,
                    "发帖开关（1=允许发布，默认；0=关闭发帖，发布/转发如实拒绝）"),
            new Entry(SOCIAL_COMMENTING_ENABLED, "int", 1, 0, 1, false,
                    "评论开关（1=允许评论/回复，默认；0=关闭评论，区别于机审与冷却）"),
            new Entry(CONTENT_ANONYMOUS_POSTING_ENABLED, "int", 1, 0, 1, false,
                    "匿名发布开关（1=允许匿名发帖/匿名评论，默认；0=拒绝新匿名写入，存量展示不受影响）"),
            new Entry(SOCIAL_DM_ENABLED, "int", 1, 0, 1, false,
                    "私信/IM 开关（1=允许发起会话与发送消息，默认；0=关闭私信）"),
            new Entry(REWARD_CHECKIN_ENABLED, "int", 1, 0, 1, false,
                    "每日签到开关（1=允许签到，默认；0=关闭签到，签到请求如实拒绝）"),
            new Entry(COMMERCE_SECONDHAND_PUBLISH_ENABLED, "int", 1, 0, 1, false,
                    "二手发布开关（1=允许发布二手商品，默认；0=关闭二手发布）"),
            new Entry(COMMERCE_SECONDHAND_ORDER_ENABLED, "int", 1, 0, 1, false,
                    "二手下单开关（1=允许下单，默认；0=关闭二手下单）"),
            new Entry(ERRAND_PUBLISH_ENABLED, "int", 1, 0, 1, false,
                    "跑腿发布开关（1=允许发布跑腿任务，默认；0=关闭跑腿发布）"),
            new Entry(ERRAND_ACCEPT_ENABLED, "int", 1, 0, 1, false,
                    "跑腿接单开关（1=允许骑手接单，默认；0=关闭跑腿接单）"),
            new Entry(MONEY_WITHDRAWAL_ENABLED, "int", 1, 0, 1, false,
                    "提现开关（1=允许提现，默认；0=关闭提现，在冻结/落账前拒绝，不冻结资金、不改账）"),
            new Entry(MONEY_PAYOUT_RECONCILE_TIMEOUT_MINUTES, "int", 120, 5, 10080, false,
                    "出款对账超时窗（分钟）：渠道异步受理提现后等待到账终态的最长时间，"
                            + "超时判失败并解冻转人工（默认 120；下限 5 防误判在途打款，上限 7 天防冻结悬置）"),
            new Entry(MONEY_WITHDRAWAL_MIN_AMOUNT_MINOR, "int", 100, 0, 10000000, true,
                    "单笔提现最低金额（分）：0=不限制；默认 100（¥1），服务端在冻结/落账前校验，"
                            + "低于门槛如实拒绝（不冻结资金、不产生账变）。client 下发小程序（2026-11-08）："
                            + "提现页按该值前置校验，拉取失败回退 100。"),
            new Entry(MONEY_DUAL_APPROVAL_THRESHOLD_MINOR, "int", 100000, 0, 100000000, false,
                    "审批中心双人复核金额门槛（分）：带金额的强操作达到门槛需两人复核，0=任何金额都双人；"
                            + "分级在申请创建时定格，调门槛只影响之后创建的单，不回改在途单（默认 ¥1000）"),
            new Entry(GROWTH_SIGN_IN_BASE_POINTS, "int", 3, 0, 100, false,
                    "签到积分基础分（连续第 1 天得分，0=不发分）"),
            new Entry(GROWTH_SIGN_IN_MAX_POINTS, "int", 10, 0, 1000, false,
                    "签到积分连续递增封顶"),
            new Entry(GROWTH_UGC_POST_DAILY_CAP, "int", 5, 0, 1000, false,
                    "发帖积分单日封顶（0=当日不发分）"),
            new Entry(GROWTH_UGC_COMMENT_DAILY_CAP, "int", 10, 0, 2000, false,
                    "评论积分单日封顶"),
            new Entry(GROWTH_UGC_LIKE_GIVEN_DAILY_CAP, "int", 20, 0, 2000, false,
                    "点赞给出积分单日封顶"),
            new Entry(GROWTH_UGC_LIKE_RECEIVED_DAILY_CAP, "int", 20, 0, 2000, false,
                    "被点赞积分单日封顶"),
            new Entry(COMMERCE_SECONDHAND_COMMENT_COOLDOWN_SECONDS, "int", 30, 0, 3600, false,
                    "二手商品留言发言冷却（秒，0=不限制；含已删行，删评不重置冷却）"),
            new Entry(COMMERCE_SECONDHAND_COMMENT_DAILY_LIMIT, "int", 50, 0, 2000, false,
                    "二手商品留言每日上限（UTC 自然日，含已删行，0=不限制）"),
            new Entry(CONTENT_REVIEW_SLA_HOURS, "int", 4, 1, 168, false,
                    "发帖人工审核 SLA（小时）：送审时固化 review_due_at，超时计入审核队列已超时口径；"
                            + "调键只影响之后送审的内容（默认 4）"),
            new Entry(COMMERCE_TRADE_PAYMENT_WINDOW_MINUTES, "int", 30, 5, 1440, true,
                    "待支付订单关闭（分钟）：下单起算，超时关闭订单并释放商品在售位；"
                            + "下界 5 分钟（0 会让未付款单永久占在售位，要彻底不关单请停用扫描任务）；默认 30"),
            new Entry(COMMERCE_TRADE_REFUND_APPROVE_WINDOW_MINUTES, "int", 120, 0, 2880, true,
                    "退款申请自动通过（分钟）：买家申请退款起算，卖家既不驳回也不处理则自动按主张额退款；"
                            + "只作用于未发货订单，0=不自动通过（默认 120＝2 小时，给卖家留处理时间）；上限 2880＝48 小时"),
            new Entry(COMMERCE_TRADE_SHIP_DEADLINE_HOURS, "int", 72, 0, 720, true,
                    "卖家发货时限（小时）：自买家声明已付款起算，超时关闭订单并记违约；0=不自动关闭（默认 72）"),
            new Entry(COMMERCE_TRADE_BUYER_AUTO_CONFIRM_HOURS, "int", 240, 0, 8760, true,
                    "买家自动确认收货（小时）：卖家标记发货后起算，买家未确认则自动视为收货；"
                            + "0=不自动（默认 240＝10 天，与行业主流 10 天一致）"),
            new Entry(COMMERCE_TRADE_RATING_WINDOW_DAYS, "int", 15, 0, 90, true,
                    "二手评价窗口（天）：订单完结后这么多天内可提交评价，超时端点直接拒绝；"
                            + "0=不设限（完结后随时可评，默认 15；这是唯一一个 0 表示放开的时限键）"),
            new Entry(CONTENT_DEFAULT_PAGE_SIZE, "int", 20, 1, 100, false, "feed/主页默认页大小"),
            new Entry(CONTENT_MAX_PAGE_SIZE, "int", 50, 10, 100, false, "单页硬上限（防绕过限流）"),
            new Entry(CONTENT_CACHE_TTL_MINUTES, "int", 5, 1, 60, false, "详情缓存 TTL（分钟）"),
            new Entry(CONTENT_LIST_CACHE_TTL_MINUTES, "int", 2, 1, 60, false, "列表缓存 TTL（分钟）"),
            new Entry(CONTENT_SEARCH_EXCERPT_CODE_POINTS, "int", 120, 16, 500, false, "搜索/通知摘要长度（码点）"),
            new Entry(CONTENT_DEFAULT_SHARE_TTL_DAYS, "int", 7, 1, 90, false, "分享令牌默认有效期（天）"),
            new Entry(CONTENT_COMMENT_PAGE_SIZE, "int", 20, 1, 100, false, "详情内嵌评论页大小"));

    public static final Map<String, Object> DEFAULTS = ENTRIES.stream()
            .collect(java.util.stream.Collectors.toUnmodifiableMap(Entry::key, Entry::defaultValue));

    /** 每键一条校验（形状层）：按声明类型检查、未知键一律拒绝（防拼错静默失效）。 */
    /**
     * 读库用：历史行里可能残留已下线的键（如 2026-11-14 删除的六个死键），这类键一律忽略、回落默认。
     *
     * <p>为什么读要宽容而写要严格：写入面必须拒绝未知键，否则拼错的键会"保存成功但不生效"；
     * 而读路径若也拒绝，一次删键就会让整张设置表读取失败，把所有键一起打成默认值——那是删键带来
     * 的连带故障，不是数据损坏。已下线的键不再有消费方，忽略它比让整个设置中心失灵安全。
     *
     * <p>已知键仍按类型严格校验（与删除前一致）：脏值会让整次读取回落默认，不出现半套生效。
     */
    public static Map<String, Object> storedTolerant(Map<String, ?> stored) {
        Map<String, ?> known = stored.entrySet().stream()
                .filter(entry -> DEFAULTS.containsKey(entry.getKey()))
                .collect(java.util.stream.Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
        return validated(known);
    }

    public static Map<String, Object> validated(Map<String, ?> overrides) {
        Map<String, Object> merged = new HashMap<>(DEFAULTS);
        for (Map.Entry<String, ?> entry : overrides.entrySet()) {
            Entry meta = ENTRIES.stream().filter(e -> e.key().equals(entry.getKey())).findFirst()
                    .orElseThrow(() -> com.feige.v2.kernel.error.ErrorCode.VALIDATION_FAILED
                            .of("未知论坛设置键: " + entry.getKey()));
            Object value = entry.getValue();
            if ("int".equals(meta.type())) {
                // 类型闸门（2026-11-07）：写入面已放开为 Object（表态档位类键是字符串），
                // 所以整数键不能再无条件 (Number) 强转——JSON 里传 "20" 或 [1] 会抛
                // ClassCastException 变成 500。这里只接受 Number 或纯数字字符串，
                // 其余一律 400，且提示里不回显原始值。
                int intValue;
                if (value instanceof Number number && isExactInt(number)) {
                    intValue = number.intValue();
                } else if (value instanceof String text && text.trim().matches("-?\\d{1,10}")) {
                    intValue = Integer.parseInt(text.trim());
                } else {
                    throw com.feige.v2.kernel.error.ErrorCode.VALIDATION_FAILED
                            .of("论坛设置 " + entry.getKey() + " 须为整数（" + meta.min() + "~" + meta.max() + "）");
                }
                if (meta.min() != null && intValue < meta.min().intValue()) {
                    throw com.feige.v2.kernel.error.ErrorCode.VALIDATION_FAILED
                            .of("论坛设置 " + entry.getKey() + " 须 ≥ " + meta.min() + "，收到 " + intValue);
                }
                if (meta.max() != null && intValue > meta.max().intValue()) {
                    throw com.feige.v2.kernel.error.ErrorCode.VALIDATION_FAILED
                            .of("论坛设置 " + entry.getKey() + " 须 ≤ " + meta.max() + "，收到 " + intValue);
                }
                merged.put(meta.key(), intValue);
                continue;
            }
            if (value == null) {
                throw com.feige.v2.kernel.error.ErrorCode.VALIDATION_FAILED
                        .of("论坛设置 " + entry.getKey() + " 不接受 null");
            }
            if (REACTION_PUBLIC_KINDS.equals(meta.key())) {
                merged.put(meta.key(), normalizedPublicKinds(String.valueOf(value)));
                continue;
            }
            if (PROFILE_MENU_ITEMS.equals(meta.key())) {
                merged.put(meta.key(), normalizedProfileMenuItems(String.valueOf(value)));
                continue;
            }
            if (REACTION_PRIMARY_KIND.equals(meta.key())) {
                String kind = String.valueOf(value).trim();
                if (!REACTION_KIND_DOMAIN.contains(kind)) {
                    throw com.feige.v2.kernel.error.ErrorCode.VALIDATION_FAILED
                            .of("论坛设置 " + REACTION_PRIMARY_KIND + " 不是合法表态档位: " + kind);
                }
                merged.put(meta.key(), kind);
                continue;
            }
            merged.put(entry.getKey(), value instanceof String text ? text : String.valueOf(value));
        }
        // 跨键一致性：主按钮档必须仍在可见集合内，否则 tap 主按钮点了没反应（静默失效）
        String primary = String.valueOf(merged.get(REACTION_PRIMARY_KIND));
        java.util.List<String> visible = java.util.Arrays.asList(
                String.valueOf(merged.get(REACTION_PUBLIC_KINDS)).split(","));
        if (!visible.contains(primary)) {
            throw com.feige.v2.kernel.error.ErrorCode.VALIDATION_FAILED
                    .of("论坛设置 " + REACTION_PRIMARY_KIND + "（" + primary + "）不在可见档位集合内");
        }
        return Map.copyOf(merged);
    }

    /** 禁止 Number.intValue() 静默截断小数、把溢出值回绕成合法整数。 */
    private static boolean isExactInt(Number value) {
        if (value instanceof java.math.BigInteger integer) {
            try { integer.intValueExact(); return true; }
            catch (ArithmeticException ex) { return false; }
        }
        if (value instanceof java.math.BigDecimal decimal) {
            try { decimal.intValueExact(); return true; }
            catch (ArithmeticException ex) { return false; }
        }
        if (value instanceof Double || value instanceof Float) {
            double number = value.doubleValue();
            return Double.isFinite(number) && number >= Integer.MIN_VALUE && number <= Integer.MAX_VALUE
                    && Math.rint(number) == number;
        }
        long number = value.longValue();
        return number >= Integer.MIN_VALUE && number <= Integer.MAX_VALUE;
    }

    /**
     * “我的”页菜单 JSON 的结构闸门：空串合法（回落内置默认）；非空必须是 1~60 项、
     * key 唯一且合法、group 在四组内、label ≤24、path 只走站内 /v2/ 或 /pages/。
     * 保存时重排成紧凑 JSON，避免换行/空白被原样入库后在审计里难以比对。
     */
    private static String normalizedProfileMenuItems(String raw) {
        String text = raw.trim();
        if (text.isEmpty()) {
            return "";
        }
        final JsonNode root;
        try {
            root = MAPPER.readTree(text);
        } catch (Exception failure) {
            throw com.feige.v2.kernel.error.ErrorCode.VALIDATION_FAILED
                    .of("论坛设置 " + PROFILE_MENU_ITEMS + " 不是合法 JSON");
        }
        if (root == null || !root.isArray() || root.isEmpty() || root.size() > PROFILE_MENU_MAX_ITEMS) {
            throw com.feige.v2.kernel.error.ErrorCode.VALIDATION_FAILED
                    .of("论坛设置 " + PROFILE_MENU_ITEMS + " 须为 1~" + PROFILE_MENU_MAX_ITEMS + " 项的数组");
        }
        Set<String> keys = new HashSet<>();
        for (JsonNode item : root) {
            if (!item.isObject()) {
                throw invalidProfileMenu("每一项必须是对象");
            }
            String key = textField(item, "key");
            if (key == null || !PROFILE_MENU_KEY.matcher(key).matches()) {
                throw invalidProfileMenu("含非法入口 key");
            }
            if (!keys.add(key)) {
                throw invalidProfileMenu("入口 key 重复: " + key);
            }
            String group = textField(item, "group");
            if (group == null || !PROFILE_MENU_GROUPS.contains(group)) {
                throw invalidProfileMenu("入口 " + key + " 的分组非法");
            }
            JsonNode labelNode = item.get("label");
            if (labelNode != null
                    && (!labelNode.isTextual() || labelNode.asText().trim().length() > PROFILE_MENU_MAX_LABEL)) {
                throw invalidProfileMenu("入口 " + key + " 的文案须为 ≤" + PROFILE_MENU_MAX_LABEL + " 字的文本");
            }
            String path = textField(item, "path");
            if (!isAllowedProfileMenuPath(path)) {
                throw invalidProfileMenu("入口 " + key + " 的目标页必须是站内 /v2/ 或 /pages/ 路径");
            }
        }
        try {
            return MAPPER.writeValueAsString(root);
        } catch (Exception failure) {
            throw com.feige.v2.kernel.error.ErrorCode.VALIDATION_FAILED
                    .of("论坛设置 " + PROFILE_MENU_ITEMS + " 无法序列化");
        }
    }

    private static boolean isAllowedProfileMenuPath(String path) {
        if (path == null || path.isEmpty() || path.length() > PROFILE_MENU_MAX_PATH) {
            return false;
        }
        if (!path.startsWith("/v2/") && !path.startsWith("/pages/")) {
            return false;
        }
        return !path.contains("..") && !path.contains("\\") && !path.contains("://");
    }

    private static String textField(JsonNode node, String name) {
        JsonNode value = node.get(name);
        return value != null && value.isTextual() ? value.asText().trim() : null;
    }

    private static com.feige.v2.kernel.error.V2Exception invalidProfileMenu(String detail) {
        return com.feige.v2.kernel.error.ErrorCode.VALIDATION_FAILED
                .of("论坛设置 " + PROFILE_MENU_ITEMS + " " + detail);
    }

    /** CSV 归一化：去空白、按值域逐档校验、去重保序；空集合拒绝（表态面板至少一档）。 */
    private static String normalizedPublicKinds(String raw) {
        java.util.LinkedHashSet<String> kinds = new java.util.LinkedHashSet<>();
        for (String token : raw.split(",")) {
            String kind = token.trim();
            if (kind.isEmpty()) {
                continue;
            }
            if (!REACTION_KIND_DOMAIN.contains(kind)) {
                throw com.feige.v2.kernel.error.ErrorCode.VALIDATION_FAILED
                        .of("论坛设置 " + REACTION_PUBLIC_KINDS + " 含未知档位: " + kind);
            }
            kinds.add(kind);
        }
        if (kinds.isEmpty()) {
            throw com.feige.v2.kernel.error.ErrorCode.VALIDATION_FAILED
                    .of("论坛设置 " + REACTION_PUBLIC_KINDS + " 不能为空（至少保留一档）");
        }
        return String.join(",", kinds);
    }

    /** client 键子集（下发小程序的只有无敏感值的展示参数）。 */
    public static Map<String, Object> clientView(Map<String, Object> resolved) {
        // 2026-10-12 修复：此前是 toUnmodifiableMap(Entry::key, resolved::get)——valueMapper 收到的
        // 是 Entry 元素本身，resolved.get(Entry) 恒为 null，toUnmodifiableMap 拒绝 null 值直接抛 NPE，
        // 使 GET /api/v2/forum-settings/client 对任何请求都 500（小程序 content.ts:59 正在消费）。
        // valueMapper 必须显式取 Entry.key() 再回查 resolved。
        // 缺键回落该条自己的 default：client 端点对"新键尚未进库/测试夹具只给部分键"应当下发默认，
        // 不能因为 toUnmodifiableMap 拒绝 null 把整个小程序配置读取打成 500。
        return ENTRIES.stream().filter(Entry::client)
                .collect(java.util.stream.Collectors.toUnmodifiableMap(Entry::key,
                        entry -> resolved.getOrDefault(entry.key(), entry.defaultValue())));
    }

    public static int intValue(Map<String, Object> resolved, String key) {
        return ((Number) resolved.get(key)).intValue();
    }

    public static String stringValue(Map<String, Object> resolved, String key) {
        return (String) resolved.get(key);
    }

    public static Duration durationMinutes(Map<String, Object> resolved, String key) {
        return Duration.ofMinutes(intValue(resolved, key));
    }

    public static Duration durationDays(Map<String, Object> resolved, String key) {
        return Duration.ofDays(intValue(resolved, key));
    }

    private ForumSettingRegistry() {
    }
}
