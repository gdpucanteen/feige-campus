package com.feige.service.domain.operation.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import lombok.experimental.Accessors;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 弹窗"不再提醒"记录实体
 * 任务 #15: 补全字段 userId, popupType, schoolId
 */
@Data @Accessors(chain = true) @TableName("bbs_popupnoremind")
public class PopupNoRemind implements Serializable {
    @TableId(type = IdType.ASSIGN_UUID)
    private String id;

    @TableField("user_id")
    private String userId;

    @TableField("popup_type")
    private String popupType;

    @TableField("school_id")
    private Long schoolId;

    @TableField(value = "create_time", fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(value = "update_time", fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;
}
