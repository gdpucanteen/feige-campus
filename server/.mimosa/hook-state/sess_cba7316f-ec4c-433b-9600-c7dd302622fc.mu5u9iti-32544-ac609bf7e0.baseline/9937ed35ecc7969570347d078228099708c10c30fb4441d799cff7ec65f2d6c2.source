package com.feige.service.domain.social.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import lombok.experimental.Accessors;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 七日情侣 — 心动广场记录
 * 迁移自旧系统云函数 sevenDayCoupleSQL 的 seven_day_square 集合
 */
@Data @Accessors(chain = true) @TableName("bbs_seven_day_square")
public class SevenDaySquare implements Serializable {
    @TableId(type = IdType.ASSIGN_ID)
    private String id;

    @TableField("user_id")
    private String userId;

    @TableField("school_id")
    private Integer schoolId;

    @TableField("batch_num")
    private String batchNum;

    @TableField("target_user_id")
    private String targetUserId;

    @TableField("like_state")
    private Integer likeState; // 1=心动, 0=取消

    @TableField(value = "create_time", fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(value = "update_time", fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;
}
