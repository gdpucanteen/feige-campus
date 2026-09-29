package com.feige.v2.commerce.domain.errand;

/**
 * 完成方式（V4 词表）。完成事实一经写入不可改写：售后争议只增加争议状态、责任结论、退款/赔付事实，
 * 不把一种完成方式改成另一种。
 */
public enum ErrandCompletionMethod {

    /** 骑手输入正确收货码完成（触发人：骑手）。 */
    RIDER_RECEIPT_CODE,
    /** 系统自动完结（触发人：到期 job，操作者类型 SYSTEM）。 */
    SYSTEM_AUTO_CONFIRM,
    /** 管理员人工完结（触发人：授权管理员，审批引用必填）。 */
    ADMIN_MANUAL;

    /** 本完成方式对应的完成态。 */
    public ErrandOrderState completionState() {
        return switch (this) {
            case RIDER_RECEIPT_CODE -> ErrandOrderState.COMPLETED_MANUAL;
            case SYSTEM_AUTO_CONFIRM -> ErrandOrderState.COMPLETED_AUTO;
            case ADMIN_MANUAL -> ErrandOrderState.COMPLETED_ADMIN;
        };
    }

    /** 完成态反向解析；非完成态返回 null。 */
    public static ErrandCompletionMethod ofState(ErrandOrderState state) {
        return switch (state) {
            case COMPLETED_MANUAL -> RIDER_RECEIPT_CODE;
            case COMPLETED_AUTO -> SYSTEM_AUTO_CONFIRM;
            case COMPLETED_ADMIN -> ADMIN_MANUAL;
            default -> null;
        };
    }
}
