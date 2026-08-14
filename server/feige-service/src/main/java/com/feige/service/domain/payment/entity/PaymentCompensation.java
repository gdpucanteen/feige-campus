package com.feige.service.domain.payment.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import lombok.experimental.Accessors;
import java.io.Serializable;
import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 资金补偿实体 — 充值入账失败/二手放款失败/赞赏结算失败的补偿队列
 * P1-T1.3/T1.6/T1.7: 消除吞异常，失败落补偿表，提供重放入口
 * status: 0=待补偿 1=已补偿 2=已放弃
 * compType: RECHARGE / ESCROW_RELEASE / ADMIRE_SETTLE
 */
@Data
@Accessors(chain = true)
@TableName("bbs_payment_compensation")
public class PaymentCompensation implements Serializable {

    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    @TableField("order_num")
    private String orderNum;

    @TableField("user_id")
    private String userId;

    @TableField("amount")
    private BigDecimal amount;

    @TableField("comp_type")
    private String compType;

    @TableField("related_id")
    private String relatedId;

    @TableField("status")
    private Integer status;

    @TableField("fail_reason")
    private String failReason;

    @TableField("retry_count")
    private Integer retryCount;

    @TableField(value = "create_time", fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(value = "update_time", fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;
}
