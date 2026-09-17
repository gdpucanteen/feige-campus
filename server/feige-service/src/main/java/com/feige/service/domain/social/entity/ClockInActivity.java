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

    /**
     * 审计P1修复: 软删标记（V60 补列）——此前 deleteActivity 物理删除，已付费用户的
     * 打卡记录失去关联主体、支付记录(pay_record)悬空，且 CLOCK_IN 退款被规则禁止，
     * 形成"钱已收、服务未履约、退款被拒"的资损闭环。软删后数据可恢复、可对账。
     */
    @TableLogic
    @TableField("deleted")
    private Integer deleted;
}
