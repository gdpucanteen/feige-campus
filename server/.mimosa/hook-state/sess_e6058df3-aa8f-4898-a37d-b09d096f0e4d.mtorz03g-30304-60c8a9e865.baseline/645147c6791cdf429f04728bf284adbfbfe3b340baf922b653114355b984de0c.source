package com.feige.service.domain.errand.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import lombok.experimental.Accessors;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 任务订单接取人关系实体 — 对齐原始 task_order_applicant 表
 */
@Data
@Accessors(chain = true)
@TableName("task_order_applicant")
public class TaskOrderApplicant implements Serializable {

    @TableId(value = "id", type = IdType.ASSIGN_UUID)
    private String id;

    @TableField("order_id")
    private String orderId;

    @TableField("applicant_id")
    private String applicantId;

    @TableField("chat_id")
    private String chatId;

    @TableField("applicant_state")
    private int applicantState;

    @TableField("confirm_time")
    private LocalDateTime confirmTime;

    @TableField(value = "create_time", fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(value = "update_time", fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;
}
