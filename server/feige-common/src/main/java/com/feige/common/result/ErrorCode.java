package com.feige.common.result;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 错误码枚举 — 替代旧系统的魔法数字
 */
@Getter
@AllArgsConstructor
public enum ErrorCode {

    // 通用错误 1xxxx
    SUCCESS(200, "成功"),
    BAD_REQUEST(400, "请求参数错误"),
    UNAUTHORIZED(401, "未登录或Token已过期"),
    FORBIDDEN(403, "无权限访问"),
    NOT_FOUND(404, "资源不存在"),
    METHOD_NOT_ALLOWED(405, "请求方法不允许"),
    CONFLICT(409, "资源冲突"),
    TOO_MANY_REQUESTS(429, "请求过于频繁，请稍后再试"),
    SYSTEM_ERROR(500, "系统内部错误"),
    SERVICE_UNAVAILABLE(503, "服务暂不可用"),

    // 用户相关 1xxxx
    USER_NOT_FOUND(10001, "用户不存在"),
    USER_ALREADY_EXISTS(10002, "用户已存在"),
    PASSWORD_INCORRECT(10003, "密码错误"),
    USER_BANNED(10004, "账号已被封禁"),
    USER_MUTED(10005, "账号已被禁言"),
    USER_NOT_VERIFIED(10006, "用户未完成实名认证"),
    TOKEN_INVALID(10007, "Token无效"),
    TOKEN_EXPIRED(10008, "Token已过期"),
    REFRESH_TOKEN_INVALID(10009, "RefreshToken无效"),
    LOGIN_FAILED(10010, "登录失败"),
    PHONE_ALREADY_BOUND(10011, "手机号已被绑定"),
    CODE_INVALID(10012, "验证码无效或已过期"),
    CODE_SEND_TOO_FREQUENTLY(10013, "验证码发送过于频繁"),
    WECHAT_API_ERROR(10014, "微信API调用失败"),

    // 帖子相关 2xxxx
    CONTENT_NOT_FOUND(20001, "帖子不存在"),
    CONTENT_ALREADY_DELETED(20002, "帖子已被删除"),
    CONTENT_NO_PERMISSION(20003, "无权操作此帖子"),
    CONTENT_SENSITIVE(20004, "帖子内容包含敏感词"),
    CONTENT_FOLD_REQUIRED(20005, "帖子需要折叠"),
    PLATE_NOT_FOUND(20006, "板块不存在"),
    PLATE_CLOSED(20007, "板块已关闭"),

    // 评论相关 3xxxx
    COMMENT_NOT_FOUND(30001, "评论不存在"),
    COMMENT_TOO_LONG(30002, "评论内容过长"),
    COMMENT_SENSITIVE(30003, "评论内容包含敏感词"),

    // 交易相关 4xxxx
    ORDER_NOT_FOUND(40001, "订单不存在"),
    ORDER_ALREADY_PAID(40002, "订单已支付"),
    ORDER_ALREADY_CANCELLED(40003, "订单已取消"),
    ORDER_EXPIRED(40004, "订单已过期"),
    INSUFFICIENT_BALANCE(40005, "余额不足"),
    PAYMENT_FAILED(40006, "支付失败"),
    REFUND_FAILED(40007, "退款失败"),
    WITHDRAW_LIMIT(40008, "提现金额超出限制"),
    WITHDRAW_PENDING(40009, "已有提现申请处理中"),

    // 跑腿相关 5xxxx
    ERRAND_NOT_FOUND(50001, "跑腿订单不存在"),
    ERRAND_ALREADY_ACCEPTED(50002, "跑腿订单已被接单"),
    ERRAND_NO_PERMISSION(50003, "无权操作此跑腿订单"),

    // 文件相关 6xxxx
    FILE_TOO_LARGE(60001, "文件过大"),
    FILE_TYPE_NOT_ALLOWED(60002, "文件类型不允许"),
    FILE_UPLOAD_FAILED(60003, "文件上传失败"),

    // AI相关 7xxxx
    AI_TOKEN_INSUFFICIENT(70001, "AI积分不足"),
    AI_SERVICE_UNAVAILABLE(70002, "AI服务暂不可用"),
    AI_QUERY_TOO_LONG(70003, "查询内容过长"),

    // 参数校验 8xxxx
    VALIDATION_ERROR(80001, "参数校验失败");

    private final int code;
    private final String message;
}
