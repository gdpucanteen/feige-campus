package com.feige.v2.commerce.domain.errand;

/** 订单风险等级（V4 词表）。MEDIUM 及以上阻断自动完结，除非订单快照带明确豁免。 */
public enum ErrandRiskLevel {
    LOW,
    MEDIUM,
    HIGH,
    CRITICAL;

    /** 该等级本身是否达到自动完结的阻断门槛（<b>不看豁免</b>）：只有 LOW 不阻断。 */
    public boolean blocksAutoCompletion() {
        return this != LOW;
    }

    /**
     * 自动完结的风险门槛判据（<b>单一真源</b>，P3-28）。
     *
     * <p>规则：LOW 从不阻断；MEDIUM / HIGH 仅在订单快照带明确豁免（{@code riskExempt}）时放行；
     * CRITICAL <b>任何情况下都不放行</b>——豁免只能救 MEDIUM / HIGH，把钱结给一张 critical 风险单
     * 在治理上不可接受。
     *
     * <p>此前这条规则在完结门槛与阻断原因两处各写了一份（且门槛那份写成
     * {@code !blocks || riskExempt && risk != CRITICAL}，靠 {@code &&} 优先级才得到正确语义），
     * 两处都改为调用本方法。
     */
    public boolean blocksAutoCompletion(boolean riskExempt) {
        return blocksAutoCompletion() && (this == CRITICAL || !riskExempt);
    }
}
