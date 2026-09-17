package com.feige.service.domain.ai.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import lombok.experimental.Accessors;
import java.io.Serializable;
import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * AI Token实体 — 对齐原始 bbs_ai_token 表
 * 记录用户的AI积分余额
 */
@Data
@Accessors(chain = true)
@TableName("bbs_ai_token")
public class AIToken implements Serializable {

    @TableId(value = "id", type = IdType.ASSIGN_UUID)
    private String id;

    @TableField("userId")
    private String userId;

    @TableField("tokenNum")
    private Integer tokenNum;

    @TableField("totalRecharge")
    private BigDecimal totalRecharge;

    @TableField("totalConsume")
    private BigDecimal totalConsume;

    @TableField(value = "createTime", fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(value = "updateTime", fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;
}
