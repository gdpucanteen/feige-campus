package com.feige.service.domain.social.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.IService;
import com.feige.service.domain.social.entity.SignUpActivity;
import com.feige.service.domain.social.entity.SignUpInfo;

import java.util.List;

public interface SignUpService extends IService<SignUpActivity> {
    SignUpActivity createActivity(SignUpActivity activity);
    Page<SignUpActivity> getActivityList(String ownerId, int kind, int state, int schoolId, int alumniOnly, int pageNum, int pageSize);
    SignUpActivity getActivityDetail(String activityId);

    /** 用户报名活动 */
    SignUpInfo signUp(String activityId, String userId, String name, String phone, String remark);

    /** 用户取消报名 */
    void cancelSignUp(String activityId, String userId);

    /** 签到 */
    void checkIn(String activityId, String userId);

    /** 获取活动报名列表 */
    Page<SignUpInfo> getSignUpList(String activityId, int page, int pageSize);

    /** 获取用户报名的活动列表 */
    Page<SignUpActivity> getMyActivities(String userId, int page, int pageSize);

    /** 检查用户是否已报名 */
    boolean hasSignedUp(String activityId, String userId);
}
