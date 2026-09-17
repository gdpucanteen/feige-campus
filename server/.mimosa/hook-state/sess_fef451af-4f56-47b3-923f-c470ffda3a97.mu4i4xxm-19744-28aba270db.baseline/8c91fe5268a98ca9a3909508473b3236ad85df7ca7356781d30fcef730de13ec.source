package com.feige.service.domain.trade.entity;

import com.baomidou.mybatisplus.annotation.*;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.feige.common.config.ImageUrlSerializer;
import lombok.Data;
import lombok.experimental.Accessors;
import java.io.Serializable;
import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * P3 架构重构: 二手商品实体（与订单分离）
 *
 * 将原 bbs_second_hand_order 一表两用拆分为:
 * - secondhand_item: 商品信息（发布、图片、分类、成色、价格）
 * - secondhand_order: 交易订单（买家、支付、担保状态）
 *
 * 迁移策略: 双写灰度 → 读新写旧 → 读新写新
 * 此实体为目标架构，当前阶段仅定义，不启用
 */
@Data
@Accessors(chain = true)
@TableName("secondhand_item")
public class SecondhandItem implements Serializable {

    @TableId(value = "id", type = IdType.ASSIGN_UUID)
    private String id;

    @TableField("school_id")
    private Integer schoolId;

    @TableField("school_area_name")
    private String schoolAreaName;

    @TableField("publisher_id")
    private String publisherId;

    @TableField("title")
    private String title;

    @TableField("content")
    private String content;

    @TableField("images")
    @JsonSerialize(using = ImageUrlSerializer.class)
    private String images; // JSON 数组，兼容旧单图

    @TableField("category")
    private String category;

    @TableField("condition_level")
    private Integer conditionLevel;

    @TableField("price")
    private BigDecimal price;

    @TableField("view_count")
    private Integer viewCount;

    @TableField("want_count")
    private Integer wantCount;

    /** 0=在售, 1=已售, 2=已下架 */
    @TableField("status")
    private Integer status;

    @TableField("pickup_point_id")
    private String pickupPointId;

    @TableField("fishtank_id")
    private String fishtankId;

    @TableField(value = "create_time", fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(value = "update_time", fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;

    @TableLogic
    @TableField(value = "deleted")
    private Integer deleted;
}
