package com.feige.v2.commerce.domain.errand;

/**
 * SLA 升级层级（6.2）：层内升级轴，只能升不能降。
 * {@link #rank} 是升级判据的唯一实现点——比较写在这里，服务层不复制第二套序。
 */
public enum ErrandSlaLayer {
    WARN(1),
    BREACH(2),
    CRITICAL(3);

    private final int rank;

    ErrandSlaLayer(int rank) {
        this.rank = rank;
    }

    /** 升级比较的唯一实现点：目标 rank 必须严格大于当前 rank 才算一次升级。 */
    public int rank() {
        return rank;
    }
}
