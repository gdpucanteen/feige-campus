package com.feige.v2.commerce.port;

import com.feige.v2.kernel.id.PublicId;

/**
 * "这单还有没有未结的仲裁/售后案"——售后冻结是否允许解冻的唯一外部判据。
 *
 * <p>{@code owner} 2026-11-10 口径：*"咱要等到这个订单完，彻底完结才行"*。天数只是下限，
 * 只要该订单还有一件 {@code FILED}（未裁决）的仲裁案，冻结期就顺延到结案那一刻。
 */
public interface SecondhandOrderOpenCasePort {

    /** 该订单是否还有未结仲裁案；查不到订单按"没有"处理（冻结照常到期，不能因为读失败把卖家的钱永远冻住）。 */
    boolean hasOpenCase(long tenantId, PublicId orderId);
}
