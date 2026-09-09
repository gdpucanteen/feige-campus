package com.feige.service.domain.social.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.feige.service.domain.social.entity.SignUpInfo;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

@Mapper
public interface SignUpInfoMapper extends BaseMapper<SignUpInfo> {

    /**
     * S13修复: 原子签到 — 条件UPDATE防竞态
     * 只在 state=0 (已报名未签到) 时更新为 state=1 (已签到)，并回写签到时间
     * 返回影响行数: 0=不存在或已签到, 1=签到成功
     */
    @Update("UPDATE bbs_signupinfo SET state = 1, checked_in_time = NOW(), update_time = NOW() " +
            "WHERE activityId = #{activityId} AND userId = #{userId} AND state = 0")
    int atomicCheckIn(@Param("activityId") String activityId, @Param("userId") String userId);

    /**
     * P0-7: 组织者按核销码核销 — 按报名记录主键 CAS 核销
     * 只在 state=0 时更新为 state=1 并回写核销时间，防并发重复核销
     * 返回影响行数: 0=已核销或已取消(竞态), 1=核销成功
     */
    @Update("UPDATE bbs_signupinfo SET state = 1, checked_in_time = NOW(), update_time = NOW() " +
            "WHERE id = #{id} AND state = 0")
    int atomicVerifyById(@Param("id") String id);

    /**
     * P0-7: 存量报名记录懒生成核销码回写
     * 仅在 verify_code IS NULL 时写入（幂等，防并发重复生成覆盖）
     * 返回影响行数: 0=已有核销码(并发下他人已写入), 1=回写成功
     */
    @Update("UPDATE bbs_signupinfo SET verify_code = #{code}, update_time = NOW() " +
            "WHERE id = #{id} AND verify_code IS NULL")
    int backfillVerifyCode(@Param("id") String id, @Param("code") String code);

    /**
     * S7修复: 原子报名计数 — 条件INSERT后自增活动当前报名人数
     * 仅在当前报名数 < quota (或 quota=0 不限) 时自增
     * 返回影响行数: 0=名额已满, 1=成功占用一个名额
     */
    @Update("UPDATE sign_up_activity SET current_count = current_count + 1 " +
            "WHERE id = #{activityId} AND (quota = 0 OR current_count < quota)")
    int atomicIncrementCount(@Param("activityId") String activityId);

    /**
     * S7修复: 取消报名时原子自减
     */
    @Update("UPDATE sign_up_activity SET current_count = current_count - 1 " +
            "WHERE id = #{activityId} AND current_count > 0")
    int atomicDecrementCount(@Param("activityId") String activityId);
}
