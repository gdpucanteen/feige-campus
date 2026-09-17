package com.feige.service.domain.errand.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import lombok.experimental.Accessors;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 跑腿订单评价实体 — BUG-P2-24新增
 * 对应表: bbs_errand_rating
 * 订单完成后可评价（1-5星 + 评价标签 + 评价内容）
 */
@Data
@Accessors(chain = true)
@TableName("bbs_errand_rating")
public class ErrandRating implements Serializable {

    @TableId(value = "id", type = IdType.ASSIGN_UUID)
    private String id;

    /** 订单ID */
    @TableField("order_id")
    private String orderId;

    /** 评价人ID（发布者） */
    @TableField("rater_id")
    private String raterId;

    /** 被评价人ID（骑手） */
    @TableField("ratee_id")
    private String rateeId;

    /** 学校ID */
    @TableField("school_id")
    private Integer schoolId;

    /** 评分: 1-5星 */
    @TableField("score")
    private Integer score;

    /** 评价标签（JSON数组，如 ["速度快","态度好"]） */
    @TableField("tags")
    private String tags;

    /** 评价内容 */
    @TableField("content")
    private String content;

    @TableField(value = "create_time", fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(value = "update_time", fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;
}
