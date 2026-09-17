package com.feige.service.domain.operation.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import lombok.experimental.Accessors;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 操作记录实体 — 对齐原始 bbs_operation_record 表 (snake_case列名)
 */
@Data
@Accessors(chain = true)
@TableName("bbs_operation_record")
public class OperationRecord implements Serializable {

    @TableId(value = "id", type = IdType.ASSIGN_UUID)
    private String id;

    @TableField("school_id")
    private int schoolId;

    @TableField("record_state")
    private int recordState;

    @TableField("operator")
    private String operator;

    @TableField("target_kind")
    private int targetKind;

    @TableField("target_id")
    private String targetId;

    @TableField("change_info")
    private String changeInfo;

    @TableField("note")
    private String note;

    @TableField("operate_time")
    private LocalDateTime operateTime;

    @TableField("banned_time")
    private LocalDateTime bannedTime;
}
