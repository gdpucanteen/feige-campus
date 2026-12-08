package com.feige.v2.kernel.error;

/**
 * V2 稳定错误协议。
 *
 * <p>规则：{@code code} 一经发布即为对外契约，不得改名或复用；{@code number} 是客户端分支判断用的
 * 稳定数字（同类别连续编号）；{@code retryable} 告诉客户端同一请求可否原样重试（配合幂等键）。
 * 新增错误码只能追加，删除必须先确认无客户端引用。
 */
public enum ErrorCode {

    // ---- 通用 / 请求 (10xxx) ----
    VALIDATION_FAILED(10_001, 400, "请求参数校验失败", false),
    RESOURCE_NOT_FOUND(10_002, 404, "资源不存在", false),
    CONFLICT(10_003, 409, "资源状态冲突", false),
    INTERNAL_ERROR(10_004, 500, "服务内部错误", true),
    MAINTENANCE_MODE(10_005, 503, "系统维护中", true),
    CLIENT_UPGRADE_REQUIRED(10_006, 426, "客户端版本过低，请升级后重试", false),
    WRITE_FROZEN(10_007, 503, "系统冻结写入中，请稍后重试", true),
    /**
     * 能力未配置（如未接入对象存储）时的显式拒绝。
     *
     * <p>存在的意义是"宁可拒绝也不静默降级"：证明材料若在没有对象存储的环境里假装受理成功，
     * 审核员看到的是空材料，而学生以为已经提交——这种错只会在半年后以纠纷形式爆出来。
     * retryable=false：重试不会让 OSS 凭据凭空出现，必须有人去配。
     */
    CAPABILITY_NOT_CONFIGURED(10_008, 503, "该能力未在当前环境配置，请联系管理员", false),
    /** 交付面标准语义：供应商回调等端点只接受声明的方法（GET 打到 POST-only 端点）。 */
    METHOD_NOT_ALLOWED(10_009, 405, "HTTP 方法不被允许", false),
    /** 交付面标准语义：回调只承认供应商声明的报文媒体类型。 */
    UNSUPPORTED_MEDIA_TYPE(10_010, 415, "不支持的请求媒体类型", false),

    // ---- 认证与会话 (20xxx) ----
    AUTH_INVALID_CREDENTIALS(20_001, 401, "账号或密码错误", false),
    AUTH_TOKEN_EXPIRED(20_002, 401, "登录状态已过期", true),
    AUTH_TOKEN_REVOKED(20_003, 401, "登录状态已失效，请重新登录", false),
    AUTH_REFRESH_REPLAY(20_004, 401, "刷新令牌重复使用，会话已全部撤销", false),
    AUTH_DEVICE_NOT_TRUSTED(20_005, 403, "该设备未被信任", false),
    AUTH_MFA_REQUIRED(20_006, 403, "需要多因素认证", false),
    AUTH_MFA_INVALID(20_007, 401, "多因素认证码错误", false),
    ACCOUNT_DISABLED(20_008, 403, "账号已被封禁", false),
    ACCOUNT_NOT_ACTIVE(20_009, 403, "账号未激活", false),
    /** 微信新客未授权手机号：无感登陆建号必须引用微信手机号授权接口拿到真实手机号。 */
    AUTH_WECHAT_NEED_PHONE(20_010, 409, "微信新客需授权手机号完成注册", false),
    /** 图形验证码不存在、已过期、已作废或答案不符；每次校验尝试都作废，重试必须重新拉图。 */
    AUTH_CAPTCHA_INVALID(20_011, 400, "图形验证码不正确或已过期，请刷新后重试", false),
    /** 账号未登记密保问题，自助找回通道不可用：显式拒绝，引导联系管理员，绝不伪装成功。 */
    AUTH_SECURITY_QUESTION_REQUIRED(20_012, 409, "该账号未登记密保问题，请联系管理员重置密码", false),
    /** 密码重置挑战不存在、已过期或已作废；客户端须从头重新发起挑战。 */
    AUTH_RESET_CHALLENGE_INVALID(20_013, 401, "重置挑战不存在或已失效，请重新发起", false),
    /** 密保答案不正确；错误计入挑战失败预算，超限后挑战作废。 */
    AUTH_SECURITY_ANSWER_MISMATCH(20_014, 401, "密保答案不正确", false),
    /**
     * 账号因连续登录失败达到阈值被临时锁定（{@code LoginLockPolicy}：默认 5 次失败锁 15 分钟）。
     *
     * <p>与 {@link #AUTH_INVALID_CREDENTIALS} 的分工：后者用于"账号或密码本身不对"；本码用于
     * "凭据可能正确、但账号此刻处于锁定期"。前端据此给出"请 N 分钟后重试"的提示而不是让用户改密码。
     * 锁定到期自动解锁，无需人工介入；retryable=false（立刻重试只会再次被拒，且不重置窗口）。
     */
    LOGIN_LOCKED(20_015, 401, "账号因连续登录失败已临时锁定，请稍后重试", false),
    /**
     * 账号被管理员禁言（只拦发帖/评论/点赞/发私信等写内容动作，不拦登录与浏览）。
     * 剩余时长由服务端拼进文案下发，本码只承担分类。
     */
    ACCOUNT_MUTED(20_016, 403, "您已被禁言，暂时无法发布内容", false),

    // ---- 授权与租户 (30xxx) ----
    ACCESS_DENIED(30_001, 403, "没有该操作权限", false),
    TENANT_MISMATCH(30_002, 403, "目标数据不属于当前学校", false),
    TENANT_SWITCH_NOT_ALLOWED(30_003, 403, "不允许切换到该学校", false),
    TENANT_CONTEXT_MISSING(30_004, 401, "缺少服务端签发的租户上下文", false),
    TENANT_DISABLED(30_005, 403, "该学校已被停用", false),
    ADMIN_ACTION_REQUIRES_APPROVAL(30_006, 409, "该管理操作需要二次确认", false),
    SCHOOL_ACTION_DENIED(30_007, 403, "当前学校准入规则限制了此操作", false),
    CONTACT_UNAVAILABLE(30_008, 403, "当前无法向此联系人投递消息", false),

    // ---- 学生认证 (35xxx) ----
    STUDENT_VERIFICATION_REQUIRED(35_001, 403, "该内容仅对已认证学生可见", false),
    STUDENT_VERIFICATION_PENDING(35_002, 403, "学生认证审核中", false),
    STUDENT_VERIFICATION_REJECTED(35_003, 403, "学生认证未通过", false),
    STUDENT_VERIFICATION_EXPIRED(35_004, 403, "学生认证已过期", false),
    STUDENT_VERIFICATION_REVOKED(35_005, 403, "学生认证已被撤销", false),
    STUDENT_VERIFICATION_DUPLICATE(35_006, 409, "已存在有效的学生认证", false),
    STUDENT_NUMBER_CONFLICT(35_007, 409, "该学号已绑定其他账号", false),
    STUDENT_VERIFICATION_DISABLED(35_008, 409, "该学校未开启学生认证", false),
    CONTENT_VISIBILITY_DENIED(35_009, 403, "内容访问策略拒绝读取", false),

    // ---- 幂等与并发 (40xxx) ----
    IDEMPOTENT_REPLAY(40_001, 409, "请求已处理，返回首次结果", false),
    IDEMPOTENT_KEY_REUSED(40_002, 409, "幂等键被不同请求体复用", false),
    OPTIMISTIC_LOCK_CONFLICT(40_003, 409, "数据已被其他操作修改，请重试", true),
    EVENT_ALREADY_CONSUMED(40_004, 200, "事件已消费", false),

    // ---- 支付与渠道 (50xxx) ----
    PAYMENT_ORDER_NOT_PAYABLE(50_001, 409, "支付订单当前不可支付", false),
    PAYMENT_GATEWAY_UNAVAILABLE(50_002, 503, "支付渠道暂不可用", true),
    PAYMENT_CALLBACK_SIGNATURE_INVALID(50_003, 400, "支付回调验签失败", false),
    PAYMENT_CALLBACK_AMOUNT_MISMATCH(50_004, 400, "支付回调金额与订单不一致", false),
    PAYMENT_CALLBACK_MERCHANT_MISMATCH(50_005, 400, "支付回调商户号不匹配", false),
    PAYMENT_CALLBACK_UNKNOWN_ORDER(50_006, 400, "支付回调订单不存在", false),
    PAYMENT_STATE_TRANSITION_DENIED(50_007, 409, "支付状态迁移非法", false),
    /**
     * 通知渠道已配置但本次投递失败（网络故障/供应商 5xx/熔断打开）。
     *
     * <p>与 {@link #CAPABILITY_NOT_CONFIGURED} 的分工：后者是"渠道根本没接"（动作在触碰状态前
     * 被拒绝），本码是"渠道接着、这次没送出去"——对不可回滚的动作（如管理员重置口令后临时密码
     * 投递失败），副作用已经发生，必须把"已生效但未送达"如实告诉调用方。retryable=true：
     * 稍后重新发起（会生成新的一次性材料）是有意义的动作。
     */
    NOTIFICATION_CHANNEL_UNAVAILABLE(50_011, 503, "通知渠道暂不可用", true),
    REFUND_EXCEEDS_PAID(50_008, 409, "退款金额超过可退余额", false),
    REFUND_ALREADY_FINAL(50_009, 409, "退款已到达终态", false),
    WITHDRAW_INSUFFICIENT_BALANCE(50_010, 409, "可提现余额不足", false),
    TRADE_FUNDS_MATCH_ONLY(50_012, 409, "平台仅提供信息撮合，不代收交易款，请与对方自行结算", false),

    // ---- 账本与结算 (55xxx) ----
    LEDGER_IMBALANCE(55_001, 500, "账本借贷不平", false),
    LEDGER_ENTRY_DUPLICATE(55_002, 409, "账本分录重复提交", false),
    LEDGER_INSUFFICIENT_BALANCE(55_003, 409, "账户余额不足", false),
    LEDGER_ACCOUNT_FROZEN(55_004, 409, "账户已冻结", false),
    SETTLEMENT_ALREADY_DONE(55_005, 409, "结算已完成", false),
    SETTLEMENT_NOT_ELIGIBLE(55_006, 409, "当前状态不可结算", false),
    RECONCILIATION_DIFFERENCE(55_007, 500, "对账存在差异，已进入补偿队列", false),

    // ---- 交易状态机 (60xxx) ----
    TRADE_STATE_TRANSITION_DENIED(60_001, 409, "订单状态迁移非法", false),
    TRADE_ALREADY_SHIPPED(60_002, 409, "订单已发货，不能直接退款", false),
    TRADE_ALREADY_COMPLETED(60_003, 409, "订单已完成", false),
    TRADE_ESCROW_NOT_RELEASED(60_004, 409, "担保资金未放款", false),
    ERRAND_RIDER_NOT_ELIGIBLE(60_005, 403, "骑手资质不符合该订单", false),
    ERRAND_ALREADY_TAKEN(60_006, 409, "订单已被接单", false),
    ERRAND_LOCATION_CONSENT_REQUIRED(60_007, 422, "接单前必须同意定位采集", false),
    ERRAND_LOCATION_FIRST_POINT_REQUIRED(60_008, 422, "接单必须携带首次有效定位", false),
    ERRAND_AUTO_COMPLETION_BLOCKED(60_009, 409, "自动完结被阻断，已进入救援队列", false),
    ERRAND_POST_SALE_WINDOW_CLOSED(60_010, 409, "售后期已结束，请走客服/仲裁路径", false),
    ERRAND_RECEIPT_CODE_INVALID(60_011, 422, "收货码不正确", false),
    ERRAND_RECEIPT_CODE_LOCKED(60_012, 429, "收货码错误次数已达上限，已锁定", false),
    ERRAND_RECEIPT_CODE_NOT_CONFIGURED(60_013, 409, "该订单没有可核验的收货码，请走管理员救援", false),
    ERRAND_EVIDENCE_POLICY_VIOLATED(60_014, 422, "证据不符合订单策略要求", false),
    ERRAND_EVIDENCE_NOT_OWNED(60_015, 403, "证据媒体不属于提交人或其他订单", false),
    ERRAND_LOCATION_REJECTED(60_016, 422, "定位上报未通过校验", false),
    ERRAND_CONTACT_WINDOW_CLOSED(60_017, 403, "手机号展示窗口已关闭", false),
    ERRAND_DISPUTE_ALREADY_OPEN(60_018, 409, "异议已打开，请等待裁决", false),
    /** 履约配置的费用区间依赖违规（起送价 > 上限等）：与证据依赖违规同为 422，页面按改配置提示。 */
    ERRAND_FEE_POLICY_VIOLATED(60_019, 422, "费用区间配置非法", false),
    /** 定向邀约（V175）：订单当前不是"可接单"态，或已经有骑手，不能再点名邀约。 */
    ERRAND_INVITE_NOT_ALLOWED(60_020, 409, "该订单当前状态不能邀约骑手", false),
    /** 定向邀约：邀约不存在，或不属于当前骑手（不区分"没有"与"不是你的"，避免探测他人邀约）。 */
    ERRAND_INVITE_NOT_FOUND(60_021, 404, "邀约不存在或已不属于你", false),
    /** 定向邀约：邀约已过期、已拒绝，或订单已经被接走，不能再回应。 */
    ERRAND_INVITE_CLOSED(60_022, 409, "邀约已过期或已结束", false),

    // ---- 内容策略与审核 (65xxx) ----
    CONTENT_STATE_TRANSITION_DENIED(65_001, 409, "内容状态迁移非法", false),
    CONTENT_REVIEW_REQUIRED(65_002, 409, "内容需先通过审核", false),
    CONTENT_DELETED(65_003, 410, "内容已删除", false),
    MEDIA_REJECTED(65_004, 400, "媒体文件不符合要求", false),
    MEDIA_QUOTA_EXCEEDED(65_005, 409, "媒体存储配额已满", false),
    /** 拉黑关系生效中（双向静默）：DM 发送被拒；重试无意义，须先解除拉黑。 */
    USER_BLOCKED(65_006, 403, "拉黑关系生效中，无法进行该操作", false),
    /** 私信正文命中本地敏感词表（R-82）：发送被拒，不落库不投递；修改文案后重发即可。 */
    DM_SENSITIVE_WORD_REJECTED(65_007, 422, "消息内容包含敏感词，发送已拦截", false),
    /**
     * 评论正文未通过机审（2026-10-24 防注水：本地敏感词命中即拒）：不落库不通知，
     * 修改文案后重发即可。与私信同型——内容侧 RISKY 走人工队列，评论没有人工队列，
     * 拒绝是唯一不产生"静默折叠"体验的降级。
     */
    COMMENT_REJECTED(65_008, 422, "评论内容未通过安全审核，请修改后再试", false),

    // ---- 限流与配额 (70xxx) ----
    RATE_LIMITED(70_001, 429, "请求过于频繁，请稍后重试", true),
    QUOTA_EXCEEDED(70_002, 409, "配额已用尽", false),
    AI_TOKEN_INSUFFICIENT(70_003, 409, "AI 额度不足", false),
    /** 陌生消息请求 3 条上限（Threads requests 同型）：对方接受前，发起方最多发出 3 条。 */
    DM_REQUEST_LIMIT(70_004, 403, "对方接受前最多发送 3 条私信", false);

    private final int number;
    private final int httpStatus;
    private final String message;
    private final boolean retryable;

    ErrorCode(int number, int httpStatus, String message, boolean retryable) {
        this.number = number;
        this.httpStatus = httpStatus;
        this.message = message;
        this.retryable = retryable;
    }

    public String code() {
        return name();
    }

    public int number() {
        return number;
    }

    public int httpStatus() {
        return httpStatus;
    }

    public String message() {
        return message;
    }

    public boolean retryable() {
        return retryable;
    }

    public V2Exception of(String detail) {
        return new V2Exception(this, detail);
    }

    public V2Exception of(String detail, Throwable cause) {
        return new V2Exception(this, detail, cause);
    }
}
