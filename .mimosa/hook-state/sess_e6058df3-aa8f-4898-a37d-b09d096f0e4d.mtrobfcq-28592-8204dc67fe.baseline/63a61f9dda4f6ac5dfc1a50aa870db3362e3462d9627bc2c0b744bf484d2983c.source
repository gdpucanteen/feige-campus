package com.feige.service.domain.trade.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import lombok.experimental.Accessors;
import java.io.Serializable;
import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * P3 架构重构: 二手交易订单实体（与商品分离）
 *
 * 状态机:
 * [买家下单] → 待支付 --(支付回调)--> 托管中 --(买家确认/7天超时)--> 已放款(入卖家钱包)
 *                |                      |--(买家申请退款-卖家同意/3天超时)--> 已退款(原路退回)
 *                |--(30min未付)--> 已取消(商品释放回在售)
 *                                       |--(任一方申请仲裁)--> 仲裁中 --(admin裁决)--> 已放款/已退款
 *
 * 此实体为目标架构，当前阶段仅定义，不启用
 */
@Data
@Accessors(chain = true)
@TableName("secondhand_order")
public class SecondhandOrder implements Serializable {

    @TableId(value = "id", type = IdType.ASSIGN_UUID)
    private String id;

    @TableField("item_id")
    private String itemId;

    /** 商品快照（JSON）— 下单时的商品信息 */
    @TableField("item_snapshot")
    private String itemSnapshot;

    @TableField("buyer_id")
    private String buyerId;

    @TableField("seller_id")
    private String sellerId;

    @TableField("amount")
    private BigDecimal amount;

    @TableField("pay_number")
    private String payNumber;

    /** 订单状态: 0=待支付, 1=托管中, 2=已放款, 3=已退款, 4=已取消, 5=仲裁中 */
    @TableField("order_status")
    private Integer orderStatus;

    /** 担保状态: 0=托管中, 1=已放款, 2=已退款, 3=退款申请中, 4=仲裁中 */
    @TableField("escrow_status")
    private Integer escrowStatus;

    @TableField("delivery_address")
    private String deliveryAddress;

    @TableField("delivery_fee")
    private BigDecimal deliveryFee;

    @TableField("pickup_point_id")
    private String pickupPointId;

    @TableField("pay_time")
    private LocalDateTime payTime;

    @TableField("confirm_time")
    private LocalDateTime confirmTime;

    @TableField("auto_confirm_deadline")
    private LocalDateTime autoConfirmDeadline;

    @TableField("finish_time")
    private LocalDateTime finishTime;

    @TableField("appeal_reason")
    private String appealReason;

    @TableField("appeal_time")
    private LocalDateTime appealTime;

    @TableField("buyer_rating")
    private Integer buyerRating;

    @TableField("buyer_review")
    private String buyerReview;

    @TableField("seller_rating")
    private Integer sellerRating;

    @TableField("seller_review")
    private String sellerReview;

    @TableField(value = "create_time", fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(value = "update_time", fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;

    @TableLogic
    @TableField(value = "deleted")
    private Integer deleted;
}
