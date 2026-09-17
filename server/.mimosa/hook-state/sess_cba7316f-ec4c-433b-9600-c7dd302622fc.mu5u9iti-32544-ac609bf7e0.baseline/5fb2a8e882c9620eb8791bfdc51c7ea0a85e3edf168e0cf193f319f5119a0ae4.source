package com.feige.service.domain.user.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import lombok.experimental.Accessors;
import java.io.Serializable;
import java.time.LocalDateTime;
import java.math.BigDecimal;

@Data @Accessors(chain = true) @TableName("bbs_focussearchrecord")
public class FocusSearchRecord implements Serializable {
    @TableId(type = IdType.ASSIGN_UUID)
    private String id;
    @TableField(value = "create_time", fill = FieldFill.INSERT)
    private LocalDateTime createTime;
    @TableField(value = "update_time", fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;
}