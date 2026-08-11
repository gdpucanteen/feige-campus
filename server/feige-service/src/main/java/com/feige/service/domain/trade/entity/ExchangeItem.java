package com.feige.service.domain.trade.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import lombok.experimental.Accessors;
import java.io.Serializable;
import java.time.LocalDateTime;

@Data @Accessors(chain = true) @TableName("bbs_exchange_item")
public class ExchangeItem implements Serializable {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String name;
    private String description;
    private String imageUrl;
    private Integer pointsRequired;
    private Integer stock;
    private Integer limitPerUser;
    private String itemType;
    private Integer isActive;
    // SVC-030修复: 新增schoolId字段用于学校隔离
    private Integer schoolId;
    @TableField(value = "create_time", fill = FieldFill.INSERT)
    private LocalDateTime createTime;
    @TableField(value = "update_time", fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;
}
