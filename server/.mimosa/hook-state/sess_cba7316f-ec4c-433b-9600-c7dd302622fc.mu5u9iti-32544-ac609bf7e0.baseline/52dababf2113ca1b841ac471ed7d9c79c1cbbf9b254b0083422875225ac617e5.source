package com.feige.service.domain.payment.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import lombok.experimental.Accessors;
import java.io.Serializable;
import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 用户钱包流水实体
 * changeType: 1=充值 2=二手放款 3=赞赏结算 4=提现冻结 5=提现成功 6=提现失败解冻 7=管理员调整 8=退款退回
 */
@Data
@Accessors(chain = true)
@TableName("bbs_user_wallet_record")
public class UserWalletRecord implements Serializable {

    @TableId(value = "id", type = IdType.ASSIGN_UUID)
    private String id;

    @TableField("user_id")
    private String userId;

    @TableField("change_type")
    private Integer changeType;

    @TableField("amount")
    private BigDecimal amount;

    @TableField("balance_after")
    private BigDecimal balanceAfter;

    @TableField("related_id")
    private String relatedId;

    @TableField("description")
    private String description;

    @TableField(value = "create_time", fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(value = "update_time", fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;
}
