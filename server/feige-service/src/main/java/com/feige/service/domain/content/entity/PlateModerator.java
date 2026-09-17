package com.feige.service.domain.content.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import lombok.experimental.Accessors;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * P2-16b: 板块版主任免（与板块创建者并存的多版主支持）
 */
@Data
@Accessors(chain = true)
@TableName("bbs_plate_moderator")
public class PlateModerator implements Serializable {

    @TableId(value = "id", type = IdType.ASSIGN_UUID)
    private String id;

    @TableField("plate_id")
    private String plateId;

    @TableField("user_id")
    private String userId;

    @TableField(value = "create_time", fill = FieldFill.INSERT)
    private LocalDateTime createTime;
}
