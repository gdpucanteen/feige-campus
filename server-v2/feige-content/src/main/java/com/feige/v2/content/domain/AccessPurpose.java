package com.feige.v2.content.domain;

/**
 * 读取意图。只有两类，且刻意不复用"用户是谁"来推断意图：
 * 审核视角必须由调用方显式声明并附带审计理由，否则管理员的普通浏览会顺手绕过认证闸门。
 */
public enum AccessPurpose {

    /** 面向用户的任何正文类出口：详情、列表、搜索摘要、分享、通知、WS、AI、评论。 */
    USER_READ,
    /** 后台审核/争议处理视角，必须 administrative 且携带审计理由。 */
    ADMIN_REVIEW
}
