package com.feige.service.domain.social.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import lombok.experimental.Accessors;
import java.io.Serializable;
import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 打卡活动 — 迁移自旧系统云函数 payClockIn / payClockInSuccess
 * 打卡支付本地化: 原云函数通过 cloud.cloudPay.unifiedOrder 创建支付，
 * 支付成功后在云数据库创建 payed_clock_in 记录并回调后端 signUp/payedSignUp
 * 新系统: 直接使用 PaymentService 创建微信支付，回调在 PaymentServiceImpl 中处理
 */
@Data @Accessors(chain = true) @TableName("bbs_clock_in_activity")
public class ClockInActivity implements Serializable {
    @TableId(type = IdType.ASSIGN_ID)
    private String id;

    @TableField("activity_name")
    private String activityName;

    @TableField("school_id")
    private Integer schoolId;

    @TableField("fee")
    private BigDecimal fee; // 打卡费用(元)

    @TableField("total_days")
    private Integer totalDays; // 需要打卡的总天数

    @TableField("reward_amount")
    private BigDecimal rewardAmount; // 完成全部打卡的奖励金额

    @TableField("state")
    private Integer state; // 0=未开始, 1=进行中, 2=已结束

    @TableField("creator_id")
    private String creatorId;

    @TableField(value = "create_time", fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(value = "update_time", fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;
}
