package com.feige.v2.commerce.domain.errand;

/** 订单风险等级（V4 词表）。MEDIUM 及以上阻断自动完结，除非订单快照带明确豁免。 */
public enum ErrandRiskLevel {
    LOW,
    MEDIUM,
    HIGH,
    CRITICAL;

    public boolean blocksAutoCompletion() {
        return this != LOW;
    }
}
