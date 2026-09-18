package com.feige.v2.social.port;

import com.feige.v2.contracts.access.ViewerAccess;
import com.feige.v2.kernel.id.PublicId;

/**
 * 用户主页隐私端口：可见性判定必须在服务端闭环。
 *
 * <p>只在前端隐藏入口是第一号事故来源——隐藏后的接口仍可被直接调用。
 * 因此"能否看主页 / 在线状态 / 历史足迹 / 是否可被关注"全部在这里给出结论，
 * 接口与展示共用同一份结果。
 *
 * <p>实现方（身份/关系上下文）负责把关注关系、黑名单与用户设置合成一个不可绕过的结论；
 * 社交侧不得再用客户端字段二次放宽。
 */
public interface UserProfilePrivacyPort {

    ProfileAccess accessOf(ViewerAccess viewer, PublicId targetUserId);

    /** 记录"谁看过谁"的足迹；端口实现方按 {@link ProfileAccess#historyVisible()} 决定是否落库。 */
    void recordVisit(ViewerAccess viewer, PublicId targetUserId);

    default void requireProfile(ViewerAccess viewer, PublicId targetUserId) {
        accessOf(viewer, targetUserId).requireProfileVisible();
    }
}
