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

    /**
     * 签到（P0-7改造: 报名记录已有核销码时必须携带正确 verifyCode 才能签到，
     * 防用户提前自签；存量无码记录保持原直接签到行为）
     *
     * @param verifyCode 用户提交的核销码，可为 null（无码记录直接签到）
     */
    void checkIn(String activityId, String userId, String verifyCode);

    /**
     * P0-7: 查询本人在某活动的报名记录（含核销码，仅本人可调）
     * 存量记录 verify_code 为 NULL 时懒生成并回写
     *
     * @return 报名记录；未报名(或已取消)返回 null
     */
    SignUpInfo getMySignUp(String activityId, String userId);

    /**
     * P0-7: 组织者按核销码核销（输入用户报出的6位码完成签到）
     * 鉴权（创建者本人/管理员）由 Controller 层校验
     *
     * @return 被核销的报名记录（state=1, checkedInTime 已写入）
     */
    SignUpInfo verifyByCode(String activityId, String code);

    /** P0-7: 统计活动已签到人数（组织者核销页展示） */
    long countCheckedIn(String activityId);

    /** 获取活动报名列表 */
    Page<SignUpInfo> getSignUpList(String activityId, int page, int pageSize);

    /** 获取用户报名的活动列表 */
    Page<SignUpActivity> getMyActivities(String userId, int page, int pageSize);

    /** 检查用户是否已报名 */
    boolean hasSignedUp(String activityId, String userId);

    /**
     * DIMC-05: 自动关闭报名截止时间已过且仍在报名中(state=0)的活动（定时任务入口）。
     * 单批有界扫描 + CAS 批量置 state=1（已结束），重复扫描天然幂等。
     *
     * @return 本轮实际关闭的活动数
     */
    int autoCloseExpiredActivities();

    /**
     * DIMC-05: 手动关闭活动（组织者或管理员，鉴权由 Controller 层校验）。
     * CAS: 仅报名中(state=0)可置已结束(state=1)；已被并发关闭/已取消时抛 CONFLICT。
     *
     * @param activityId    活动 ID
     * @param operatorUserId 操作人 ID（审计日志）
     */
    void closeActivity(String activityId, String operatorUserId);

    /**
     * DIMC-03 (dim-consistency B-5): 组织者注销时关闭其名下报名中(state=0)的活动 —
     * CAS 批量置已结束(state=1)，堵住"组织者注销后报名入口不死、核销码永远无人扫"。
     * <p>已报名记录(state in 0,1)保持不动，不影响已报名用户；核销码随活动关闭自然失效
     * （组织者线下知悉，DIMC-03 设计豁免项）。幂等：重复调用 affected=0。
     * <p>整体 try-catch，失败仅 log.error 留人工兜底，绝不向调用方抛出。
     *
     * @param ownerId 注销组织者用户ID
     * @return 实际关闭的活动数量
     */
    int closeOpenActivitiesForDeletion(String ownerId);
}
