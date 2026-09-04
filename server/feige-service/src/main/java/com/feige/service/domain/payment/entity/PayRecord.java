package com.feige.service.domain.payment.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import lombok.experimental.Accessors;
import java.io.Serializable;
import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 支付记录实体 — 对齐原始 bbs_pay_record 表
 */
@Data
@Accessors(chain = true)
@TableName("bbs_pay_record")
public class PayRecord implements Serializable {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    @TableField("userId")
    private String userId;

    @TableField("orderNum")
    private String orderNum;

    @TableField("amount")
    private BigDecimal amount;

    @TableField("payType")
    private String payType;

    @TableField("payState")
    private Integer payState;

    @TableField("payKind")
    private String payKind;

    /** 订单类型: ORDER(跑腿) / SIGNUP(报名) / VIP(会员) / RECHARGE(充值) / SEVEN_DAY(七日情侣) */
    @TableField("orderType")
    private String orderType;

    @TableField("relatedId")
    private String relatedId;

    @TableField("schoolId")
    private Integer schoolId;

    @TableField("transactionId")
    private String transactionId;

    @TableField("refundAmount")
    private BigDecimal refundAmount;

    @TableField("refundNum")
    private String refundNum;

    /** 微信商家转账批次号；提现回调必须与明细号同时匹配。 */
    @TableField("transferBatchNum")
    private String transferBatchNum;

    @TableField(value = "createTime", fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(value = "updateTime", fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;
}
