package com.feige.v2.social.port;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;

/**
 * 主页访问结论。
 *
 * @param profileVisible 主页与内容列表是否可见
 * @param onlineVisible  在线状态（含"最后活动时间"）是否可见
 * @param historyVisible 浏览足迹/历史访问记录是否可见
 * @param followAllowed  是否允许被关注（黑名单、受限账号在这里断）
 * @param denial         拒绝时对外披露的稳定错误码
 */
public record ProfileAccess(boolean profileVisible, boolean onlineVisible, boolean historyVisible,
                            boolean followAllowed, ErrorCode denial) {

    public static ProfileAccess full() {
        return new ProfileAccess(true, true, true, true, null);
    }

    /** 全隐藏时错误码必填：否则接口层会自己决定"不存在"还是"无权"，两条路径泄漏程度不同。 */
    public static ProfileAccess hidden(ErrorCode denial) {
        if (denial == null) {
            throw new IllegalArgumentException("拒绝结论必须携带稳定错误码");
        }
        return new ProfileAccess(false, false, false, false, denial);
    }

    public void requireProfileVisible() {
        if (!profileVisible) {
            throw (denial == null ? ErrorCode.ACCESS_DENIED : denial).of("主页不可见");
        }
    }

    public PublicId requireTarget(PublicId targetUserId) {
        if (targetUserId == null) {
            throw ErrorCode.VALIDATION_FAILED.of("缺少目标用户");
        }
        return targetUserId;
    }
}
