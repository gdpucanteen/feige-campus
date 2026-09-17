package com.feige.service.domain.errand.entity;

import com.baomidou.mybatisplus.annotation.*;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.feige.common.config.ImageUrlSerializer;
import lombok.Data;
import lombok.experimental.Accessors;
import java.io.Serializable;
import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 任务订单实体 ??对齐原始 task_order ??
 */
@Data
@Accessors(chain = true)
@TableName("task_order")
public class TaskOrder implements Serializable {

    @TableId(value = "order_id", type = IdType.ASSIGN_UUID)
    private String orderId;

    @TableField("publisher_id")
    private String publisherId;

    @TableField("order_kind")
    private int orderKind;

    @TableField("order_state")
    private int orderState;

    @TableField("order_content")
    private String orderContent;

    @TableField("order_img")
    @JsonSerialize(using = ImageUrlSerializer.class)
    private String orderImg;

    @TableField("order_start_place")
    private String orderStartPlace;

    @TableField("order_end_place")
    private String orderEndPlace;

    @TableField("applicant_major")
    private String applicantMajor;

    @TableField("applicant_qualification")
    private String applicantQualification;

    @TableField("order_remark")
    private String orderRemark;

    @TableField("order_cost")
    private BigDecimal orderCost;

    @TableField("school_id")
    private int schoolId;

    @TableField("appeal_reason")
    private String appealReason;

    @TableField("appeal_time")
    private LocalDateTime appealTime;

    @TableField("start_time")
    private LocalDateTime startTime;

    @TableField("confirm_time")
    private LocalDateTime confirmTime;

    @TableField("finish_time")
    private LocalDateTime finishTime;

    @TableField("order_deadline")
    private LocalDateTime orderDeadline;

    @TableField(value = "create_time", fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(value = "update_time", fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;

    @TableLogic
    @TableField(value = "deleted")
    private Integer deleted;
}
