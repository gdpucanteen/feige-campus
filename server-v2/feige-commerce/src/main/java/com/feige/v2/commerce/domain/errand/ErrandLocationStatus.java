package com.feige.v2.commerce.domain.errand;

/** 定位状态（V4 词表）。异常必须真实下发用户端与后台，不能伪装成功。 */
public enum ErrandLocationStatus {
    /** 骑手未同意定位采集（接单前置门槛未满足）。 */
    CONSENT_REQUIRED,
    /** 正常持续上报。 */
    ACTIVE,
    /** 超过过期阈值没有新有效点。 */
    STALE,
    /** 检测到跳点（速度/距离阈值超限）。 */
    JUMP_DETECTED,
    /** 骑手端上报网络不可用（允许离线补报）。 */
    NETWORK_UNAVAILABLE,
    /** 送达待确认后停止实时采集。 */
    STOPPED;

    public boolean healthy() {
        return this == ACTIVE;
    }
}
