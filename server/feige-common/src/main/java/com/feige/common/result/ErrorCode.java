package com.feige.common.result;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 错误码枚举 — 替代旧系统的魔法数字
 * <p>
 * i18n: 每个 ErrorCode 同时持有 messageKey, 对应 messages_*.properties 中的 key。
 * 前端通过 Accept-Language 头决定后端返回哪种语言的错误消息。
 */
@Getter
@AllArgsConstructor
public enum ErrorCode {

    // 通用错误
    SUCCESS(200, "成功", "common.success"),
    BAD_REQUEST(400, "请求参数错误", "common.bad_request"),
    UNAUTHORIZED(401, "未登录或Token已过期", "common.unauthorized"),
    FORBIDDEN(403, "无权限访问", "common.forbidden"),
    NOT_FOUND(404, "资源不存在", "common.not_found"),
    METHOD_NOT_ALLOWED(405, "请求方法不允许", "common.method_not_allowed"),
    CONFLICT(409, "资源冲突", "common.conflict"),
    TOO_MANY_REQUESTS(429, "请求过于频繁，请稍后再试", "common.too_many_requests"),
    SYSTEM_ERROR(500, "系统内部错误", "common.system_error"),
    SERVICE_UNAVAILABLE(503, "服务暂不可用", "common.service_unavailable"),
    // BUG-3修复: 原 code=409 与 CONFLICT 重复，fromCode 线性扫描永远命中先声明的 CONFLICT，
    // 导致并发冲突文案被"资源冲突"顶替。改为 40901 消除重复码（HTTP 状态仍映射为 409）。
    CONCURRENT_UPDATE_FAILED(40901, "操作冲突，数据已被其他请求修改，请刷新后重试", "common.concurrent_update_failed"),

    // 用户相关 1xxxx
    USER_NOT_FOUND(10001, "用户不存在", "user.not_found"),
    USER_BANNED(10004, "账号已被封禁", "user.banned"),
    TOKEN_INVALID(10007, "Token无效", "user.token_invalid"),
    REFRESH_TOKEN_INVALID(10009, "RefreshToken无效", "user.refresh_token_invalid"),
    CODE_INVALID(10012, "验证码无效或已过期", "user.code_invalid"),
    CODE_SEND_TOO_FREQUENTLY(10013, "验证码发送过于频繁", "user.code_send_too_frequently"),
    WECHAT_API_ERROR(10014, "微信API调用失败", "user.wechat_api_error"),
    /** SVC-012: openId 重复冲突 */
    OPENID_DUPLICATE(10016, "登录冲突，请重试", "user.openid_duplicate"),

    // 帖子相关 2xxxx
    CONTENT_NOT_FOUND(20001, "帖子不存在", "content.not_found"),
    CONTENT_ALREADY_DELETED(20002, "帖子已被删除", "content.already_deleted"),
    CONTENT_NO_PERMISSION(20003, "无权操作此帖子", "content.no_permission"),

    // 交易相关 4xxxx
    ORDER_NOT_FOUND(40001, "订单不存在", "order.not_found"),
    ORDER_ALREADY_PAID(40002, "订单已支付", "order.already_paid"),
    INSUFFICIENT_BALANCE(40005, "余额不足", "order.insufficient_balance"),
    PAYMENT_FAILED(40006, "支付失败", "order.payment_failed"),
    WITHDRAW_LIMIT(40008, "提现金额超出限制", "order.withdraw_limit"),

    // 跑腿相关 5xxxx
    ERRAND_NOT_FOUND(50001, "跑腿订单不存在", "errand.not_found"),
    ERRAND_ALREADY_ACCEPTED(50002, "跑腿订单已被接单", "errand.already_accepted"),
    ERRAND_NO_PERMISSION(50003, "无权操作此跑腿订单", "errand.no_permission"),

    // 文件相关 6xxxx
    FILE_TOO_LARGE(60001, "文件过大", "file.too_large"),
    FILE_TYPE_NOT_ALLOWED(60002, "文件类型不允许", "file.type_not_allowed"),
    FILE_UPLOAD_FAILED(60003, "文件上传失败", "file.upload_failed"),

    // AI相关 7xxxx
    AI_TOKEN_INSUFFICIENT(70001, "AI积分不足", "ai.token_insufficient"),

    // 参数校验 8xxxx
    VALIDATION_ERROR(80001, "参数校验失败", "validation.error");

    private final int code;
    private final String message;
    /** i18n message key, 对应 messages_*.properties 中的 key */
    private final String messageKey;

    /**
     * 根据 code 查找 ErrorCode
     */
    public static ErrorCode fromCode(int code) {
        for (ErrorCode ec : values()) {
            if (ec.code == code) return ec;
        }
        return SYSTEM_ERROR;
    }
}
