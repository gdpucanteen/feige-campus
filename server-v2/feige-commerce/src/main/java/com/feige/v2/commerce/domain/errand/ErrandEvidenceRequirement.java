package com.feige.v2.commerce.domain.errand;

/** 证据策略（V4 词表）：按服务类型 × 阶段在订单创建时冻结。 */
public enum ErrandEvidenceRequirement {
    REQUIRED,
    OPTIONAL,
    DISABLED
}
