package com.feige.service.domain.trade.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import lombok.experimental.Accessors;
import java.io.Serializable;
import java.time.LocalDateTime;

@Data @Accessors(chain = true) @TableName("bbs_exchange_record")
public class ExchangeRecord implements Serializable {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String userId;
    private Long itemId;
    private Integer pointsSpent;
    private String status;
    @TableField(value = "create_time", fill = FieldFill.INSERT)
    private LocalDateTime createTime;
}
