package com.feige.service.domain.social.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import lombok.experimental.Accessors;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 积分记录实体 — 对齐原始 bbs_score_record 表结构
 */
@Data
@Accessors(chain = true)
@TableName("bbs_score_record")
public class ScoreRecord implements Serializable {

    @TableId(value = "id", type = IdType.AUTO)
    private Integer id;

    @TableField("user_id")
    private String userId;

    @TableField("action_type")
    private int actionType;

    @TableField("related_id")
    private String relatedId;

    @TableField("change_num")
    private int changeNum;

    @TableField("new_score")
    private Integer newScore;

    @TableField(value = "create_time", fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(value = "update_time", fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;
}
