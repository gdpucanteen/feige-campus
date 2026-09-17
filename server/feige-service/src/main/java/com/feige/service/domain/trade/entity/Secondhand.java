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
 * 二手交易订单实体 ??完全对齐原始 bbs_second_hand_order 表结??
 * 迁移说明: 旧实体名 SecondHandOrder ??新实体名 Secondhand（但表名和字段不变）
 *
 * ⚠️ Bug Fix: 之前??Secondhand 实体使用了错误的表名 bbs_secondhand 和不存在的字??
 *            (createdAt/updatedAt/deletedAt)，现已修正为对齐旧数据库 bbs_second_hand_order
 */
@Data
@Accessors(chain = true)
@TableName("bbs_second_hand_order")
public class Secondhand implements Serializable {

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

    @TableField("publisher_id")
    private String publisherId;

    @TableField("order_pay_number")
    private String orderPayNumber;

    @TableField("order_kind")
    private String orderKind;

    /**
     * P1: 成色/新旧程度
     * 0=全新, 1=几乎全新, 2=轻微使用痕迹, 3=明显使用痕迹
     */
    @TableField("condition_level")
    private Integer conditionLevel;

    @TableField("order_state")
    private Integer orderState;

    @TableField("state_before_refund")
    private Integer stateBeforeRefund;

    @TableField("order_title")
    private String orderTitle;

    @TableField("order_content")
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
    @JsonSerialize(using = ImageUrlSerializer.class)
    private String orderImg;

    @TableField("order_remark")
    private String orderRemark;

    @TableField("order_cost")
    private BigDecimal orderCost;

    /**
     * P0(PM-二手): 划线原价（展示用，可空）
     */
    @TableField("origin_price")
    private BigDecimal originPrice;

    /**
     * P0(PM-二手): 可议价标签（可小刀）0=否 1=可议价
     */
    @TableField("negotiable")
    private Integer negotiable;

    @TableField("applicant_id")
    private String applicantId;

    @TableField("applicant_qualification")
    private String applicantQualification;

    @TableField("order_deadline")
    private LocalDateTime orderDeadline;

    @TableField("appeal_reason")
    private String appealReason;

    @TableField("appeal_time")
    private LocalDateTime appealTime;

    /**
     * P0(PM-二手): 退款凭证图片URL(JSON数组, ≤6张) — 买家申请退款时上传，
     * 管理端仲裁列表/详情直接透传展示
     */
    @TableField("refund_evidence")
    private String refundEvidence;

    @TableField("start_time")
    private LocalDateTime startTime;

    @TableField("confirm_time")
    private LocalDateTime confirmTime;

    @TableField("finish_time")
    private LocalDateTime finishTime;

    /**
     * BUG-P1-13: 担保交易状态
     * 0=待确认(买家未确认收货), 1=已确认(已打款卖家), 2=已退款
     */
    @TableField("escrow_state")
    private Integer escrowState;

    /**
     * PM-二手 P1: 卖家填写的发货/运单号（escrowState=0 已付款待发货态可填写/更正，≤64字符）
     */
    @TableField("delivery_no")
    private String deliveryNo;

    /**
     * PM-二手 P1: 卖家标记发货时间（首次填写时写入，买家订单/详情透出展示）
     */
    @TableField("delivered_time")
    private LocalDateTime deliveredTime;

    @TableField(value = "create_time", fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(value = "update_time", fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;

    /**
     * P2: 买家对卖家的评分 (1-5, null=未评价)
     */
    @TableField("order_buyer_rating")
    private Integer orderBuyerRating;

    /**
     * P2: 买家评价内容
     */
    @TableField("order_buyer_review")
    private String orderBuyerReview;

    /**
     * P2: 买家评价时间
     */
    @TableField("order_buyer_review_time")
    private LocalDateTime orderBuyerReviewTime;

    /**
     * P2: 卖家对买家的评分 (1-5, null=未评价)
     */
    @TableField("order_seller_rating")
    private Integer orderSellerRating;

    /**
     * P2: 卖家评价内容
     */
    @TableField("order_seller_review")
    private String orderSellerReview;

    /**
     * P2: 卖家评价时间
     */
    @TableField("order_seller_review_time")
    private LocalDateTime orderSellerReviewTime;

    /**
     * P2-9.6: 买家评价交易标签（逗号分隔，如：出货快,描述相符）
     */
    @TableField("order_buyer_review_tags")
    private String orderBuyerReviewTags;

    /**
     * P2-9.6: 卖家评价交易标签（逗号分隔）
     */
    @TableField("order_seller_review_tags")
    private String orderSellerReviewTags;

    @TableLogic
    @TableField(value = "deleted")
    private Integer deleted;

    /**
     * P2: "我想要"人数（瞬态，detail 接口按 want 表聚合填充，不落库）
     */
    @TableField(exist = false)
    private Long wantCount;
}
