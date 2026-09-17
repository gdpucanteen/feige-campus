package com.feige.service.domain.trade.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import lombok.experimental.Accessors;
import java.io.Serializable;
import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 二手交易骑手余额流水实体 — 对齐 bbs_secondhand_balance_record 表
 */
@Data
@Accessors(chain = true)
@TableName("bbs_secondhand_balance_record")
public class SecondHandBalanceRecord implements Serializable {

    @TableId(type = IdType.ASSIGN_UUID)
    private String id;

    @TableField("rider_id")
    private String riderId;

    @TableField("user_id")
    private String userId;

    @TableField("change_type")
    private Integer changeType;

    @TableField("amount")
    private BigDecimal amount;

    @TableField("balance_after")
    private BigDecimal balanceAfter;

    @TableField("order_id")
    private String orderId;

    @TableField("description")
    private String description;

    @TableField(value = "create_time", fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(value = "update_time", fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;
}
