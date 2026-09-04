package com.feige.service.domain.errand.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import lombok.experimental.Accessors;
import com.fasterxml.jackson.annotation.JsonIgnore;
import java.io.Serializable;
import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 跑腿骑手实体 — 对齐原始 bbs_errand_rider 表
 */
@Data
@Accessors(chain = true)
@TableName("bbs_errand_rider")
public class ErrandRider implements Serializable {
    @TableId(value = "id", type = IdType.ASSIGN_UUID)
    private String id;
    @TableField("user_id")
    private String userId;
    @TableField("school_id")
    private int schoolId;
    @TableField("real_name")
    private String realName;
    @TableField("id_card")
    @JsonIgnore
    private String idCard;
    @TableField("student_id")
    @JsonIgnore
    private String studentId;
    @TableField("qualification_img")
    @JsonIgnore
    private String qualificationImg;
    @TableField("audit_state")
    private Integer auditState;
    @TableField("balance")
    @JsonIgnore
    private BigDecimal balance;
    @TableField("total_income")
    private BigDecimal totalIncome;
    @TableField("total_orders")
    private Integer totalOrders;
    @TableField("rating")
    private Double rating;
    @TableField("is_banned")
    private Integer isBanned;
    @TableField(value = "create_time", fill = FieldFill.INSERT)
    private LocalDateTime createTime;
    @TableField(value = "update_time", fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;
}
