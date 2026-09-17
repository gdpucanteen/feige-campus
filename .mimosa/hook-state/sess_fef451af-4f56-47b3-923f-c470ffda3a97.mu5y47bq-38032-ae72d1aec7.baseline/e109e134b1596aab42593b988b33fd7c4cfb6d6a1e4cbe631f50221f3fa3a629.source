package com.feige.service.domain.social.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import lombok.experimental.Accessors;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 打卡记录 — 用户每日打卡记录
 * 迁移自旧系统 payed_clock_in 云数据库集合 + sign_up_clock 前端逻辑
 */
@Data @Accessors(chain = true) @TableName("bbs_clock_in_record")
public class ClockInRecord implements Serializable {
    @TableId(type = IdType.ASSIGN_ID)
    private String id;

    @TableField("user_id")
    private String userId;

    @TableField("activity_id")
    private String activityId;

    @TableField("school_id")
    private Integer schoolId;

    @TableField("clock_date")
    private LocalDateTime clockDate; // 打卡日期

    @TableField("day_index")
    private Integer dayIndex; // 第几天打卡(1-based)

    @TableField("pay_order_num")
    private String payOrderNum; // 支付订单号(关联PayRecord)

    @TableField("state")
    private Integer state; // 0=待支付, 1=已支付已打卡, 2=已完成全部打卡

    @TableField("reward_status")
    private Integer rewardStatus; // 0=奖励未发放, 1=奖励已发放 (修复Bug#18: CAS防重复发放)

    @TableField(value = "create_time", fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(value = "update_time", fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;
}
