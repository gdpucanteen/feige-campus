package com.feige.v2.commerce.domain.errand;

import com.feige.v2.kernel.error.ErrorCode;

/**
 * 跑腿履约主状态（V4 词表，与 SQL/OpenAPI/TypeScript/事件/指标/审计逐字一致）。
 *
 * <p>付款轴与结算轴仍由 {@code PaymentState}/{@code SettlementState} 独立承载；本枚举只回答
 * "履约进行到哪一步"。完成态一分为三（{@link ErrandCompletionMethod}），完成事实一经写入不可改写；
 * 异常态（{@code CANCELLED}/{@code DISPUTED}/{@code POST_COMPLETION_DISPUTE}）不能被骑手普通按钮跳过。
 */
public enum ErrandOrderState {

    /** 已下单，等待支付。 */
    UNPAID,
    /** 已支付，等待骑手接单（接单广场池）。 */
    PAID,
    /** 已被骑手接单（CAS 保证唯一胜出者），履约中。 */
    ACCEPTED,
    /** 已取货。 */
    PICKED_UP,
    /** 已送达，等待用户确认（收货码完成 / 默认到期自动完结 / 管理员人工完结）。 */
    DELIVERED_AWAITING_CONFIRMATION,
    /** 骑手收货码完成（终态）。 */
    COMPLETED_MANUAL,
    /** 系统自动完结（终态）。 */
    COMPLETED_AUTO,
    /** 管理员人工完结（终态）。 */
    COMPLETED_ADMIN,
    /** 已取消（用户取消 / 管理员取消 / 超时过期 / 骑手违约回退，见 CloseKind）。 */
    CANCELLED,
    /** 用户异议已打开，自动完结被阻断；等待客服/管理员裁决。 */
    DISPUTED,
    /** 售后期争议（完成事实不改写，只增加争议事实）。 */
    POST_COMPLETION_DISPUTE;

    /** 完成、取消是终态；售后期争议不是终态——它必须还原到原完成态。 */
    public boolean terminal() {
        return this == COMPLETED_MANUAL || this == COMPLETED_AUTO || this == COMPLETED_ADMIN
                || this == CANCELLED;
    }

    /**
     * 这一单是否还"占着"它的来源单（同源去重闸只认这个口径）。
     *
     * <p>判据是**货到手没**，不是状态机走到哪：只要货还没确认到买家手里，这笔买卖就没结束，
     * 再发一张跑腿单就是重复跑；一旦完成（三种完成态）或取消，来源单就自由了。
     *
     * <p>{@link #POST_COMPLETION_DISPUTE} **不占**：售后期争议必然发生在"完成事实已写入"之后，
     * 那时这笔二手交易已经双方确认过了。把它算成在途，会让"退货上门取件"这类正当的第二趟腿
     * 被自己的历史单挡住——这是 2026-11-09 owner 拍板的口径。
     *
     * <p>注意它与 {@link #terminal()} 不同：{@code POST_COMPLETION_DISPUTE} 对结算/过期仍是"未终态"
     * （完成事实要保留、争议要能还原），只有"占不占来源单"这一件事上它已经放手了。
     */
    public boolean occupiesSource() {
        return this == UNPAID || this == PAID || this == ACCEPTED || this == PICKED_UP
                || this == DELIVERED_AWAITING_CONFIRMATION || this == DISPUTED;
    }

    /** 已有骑手承接的态（接单后的全部履约链路）。 */
    public boolean accepted() {
        return this == ACCEPTED || inFulfilment() || awaitingConfirmation() || completed()
                || this == DISPUTED || this == POST_COMPLETION_DISPUTE;
    }

    /** 骑手仍在执行、可能被违约回退的进行中态。 */
    public boolean inFulfilment() {
        return this == ACCEPTED || this == PICKED_UP;
    }

    public boolean awaitingConfirmation() {
        return this == DELIVERED_AWAITING_CONFIRMATION;
    }

    /**
     * 货是否已经离开卖家（骑手已取货及之后）。
     *
     * <p>二手取消窗口的判据：还没取货 = 货还在卖家手上，买家反悔可以直接取消跑腿单、一分钱不付；
     * 已取货 = 骑手已经投入，必须等这张跑腿单结案，二手单才能取消（owner 2026-11-10 口径）。
     */
    public boolean pickedUpOrLater() {
        return this == PICKED_UP || this == DELIVERED_AWAITING_CONFIRMATION || completed()
                || this == DISPUTED || this == POST_COMPLETION_DISPUTE;
    }

    public boolean completed() {
        return this == COMPLETED_MANUAL || this == COMPLETED_AUTO || this == COMPLETED_ADMIN;
    }

    /** 用户可以发起（售后期）争议的完成态。 */
    public boolean disputeOpenable() {
        return awaitingConfirmation() || completed();
    }

    /**
     * 合法主流程迁移。{@code ACCEPTED → PAID} 是唯一的"回退"边，专供骑手放弃接单（P2-31）：
     * 订单回到接单广场，发布者不必重新下单付款。{@code PICKED_UP} 之后没有回退边——
     * 货已在骑手手上，"放回池子"会让同一单被两位骑手同时持有。
     */
    public boolean canMoveTo(ErrandOrderState target) {
        return switch (this) {
            case UNPAID -> target == PAID || target == CANCELLED;
            case PAID -> target == ACCEPTED || target == CANCELLED;
            case ACCEPTED -> target == PICKED_UP || target == CANCELLED || target == PAID;
            case PICKED_UP -> target == DELIVERED_AWAITING_CONFIRMATION || target == CANCELLED;
            case DELIVERED_AWAITING_CONFIRMATION -> target == COMPLETED_MANUAL
                    || target == COMPLETED_AUTO || target == COMPLETED_ADMIN || target == DISPUTED;
            case DISPUTED -> target == DELIVERED_AWAITING_CONFIRMATION || target == COMPLETED_ADMIN
                    || target == CANCELLED;
            case COMPLETED_MANUAL, COMPLETED_AUTO, COMPLETED_ADMIN ->
                    target == POST_COMPLETION_DISPUTE;
            case POST_COMPLETION_DISPUTE -> target == COMPLETED_MANUAL || target == COMPLETED_AUTO
                    || target == COMPLETED_ADMIN;
            case CANCELLED -> false;
        };
    }

    public ErrandOrderState requireCanMoveTo(ErrandOrderState target, String action) {
        if (!canMoveTo(target)) {
            throw ErrorCode.TRADE_STATE_TRANSITION_DENIED.of(action + " 非法：" + this + " → " + target);
        }
        return target;
    }
}
