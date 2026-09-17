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
     * 只在 state=0 (已报名未签到) 时更新为 state=1 (已签到)
     * 返回影响行数: 0=不存在或已签到, 1=签到成功
     */
    @Update("UPDATE bbs_signupinfo SET state = 1, update_time = NOW() " +
            "WHERE activityId = #{activityId} AND userId = #{userId} AND state = 0")
    int atomicCheckIn(@Param("activityId") String activityId, @Param("userId") String userId);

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
