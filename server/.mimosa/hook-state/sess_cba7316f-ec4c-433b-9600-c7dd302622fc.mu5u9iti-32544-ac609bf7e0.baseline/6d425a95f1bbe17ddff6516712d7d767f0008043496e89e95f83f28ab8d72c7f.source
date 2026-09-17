package com.feige.service.domain.errand.entity;

import com.baomidou.mybatisplus.annotation.*;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;
import lombok.experimental.Accessors;
import java.io.Serializable;
import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 跑腿订单实体 ??对齐原始 bbs_errand_order 表结??
 */
@Data
@Accessors(chain = true)
@TableName("bbs_errand_order")
public class ErrandOrder implements Serializable {

    @TableId(value = "id", type = IdType.ASSIGN_UUID)
    private String id;

    @TableField("school_id")
    private Integer schoolId;

    @TableField("school_area_name")
    private String schoolAreaName;

    @TableField("real_read_num")
    private Integer realReadNum;

    @TableField("read_num")
    private Integer readNum;

    @TableField("impression")
    private Integer impression;

    @TableField("publisher_id")
    private String publisherId;

    @TableField("order_pay_number")
    private String orderPayNumber;

    @TableField("order_kind")
    private String orderKind;

    @TableField("order_state")
    private Integer orderState;

    @TableField("is_public")
    private Integer isPublic;

    @TableField("order_title")
    @NotBlank(message = "订单标题不能为空")
    @Size(max = 100, message = "订单标题不能超过100字")
    private String orderTitle;

    @TableField("order_content")
    @NotBlank(message = "订单内容不能为空")
    @Size(max = 1000, message = "订单内容不能超过1000字")
    private String orderContent;

    @TableField("order_start_place")
    private String orderStartPlace;

    @TableField("order_end_place")
    private String orderEndPlace;

    @TableField("order_code")
    private String orderCode;

    @TableField("order_contact")
    private String orderContact;

    @TableField("order_img")
    private String orderImg;

    @TableField("order_remark")
    private String orderRemark;

    @TableField("order_cost")
    private BigDecimal orderCost;

    @TableField("rider_income")
    private BigDecimal riderIncome;

    @TableField("commission_amount")
    private BigDecimal commissionAmount;

    @TableField("applicant_id")
    private String applicantId;

    @TableField("applicant_img")
    private String applicantImg;

    @TableField("applicant_qualification")
    private String applicantQualification;

    @TableField("order_deadline")
    private LocalDateTime orderDeadline;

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

    /** V40: 取件凭证照片URL（仅本单骑手可上传，https，≤512） */
    @TableField("pickup_photo_url")
    private String pickupPhotoUrl;

    /** V40: 送达凭证照片URL（仅本单骑手可上传，confirmFinish 前后均可补传，https，≤512） */
    @TableField("deliver_photo_url")
    private String deliverPhotoUrl;

    @TableField(value = "create_time", fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(value = "update_time", fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;

    @TableLogic
    @TableField(value = "deleted")
    private Integer deleted;
}
