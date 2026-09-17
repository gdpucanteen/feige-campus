package com.feige.service.domain.content.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import lombok.experimental.Accessors;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 点赞/收藏记录实体 — BUG-P2-1
 * 将 Redis Set 中的点赞/收藏数据持久化到 DB，防止 Redis 重启后数据丢失
 */
@Data
@Accessors(chain = true)
@TableName("bbs_like_record")
public class LikeRecord implements Serializable {

    @TableId(type = IdType.ASSIGN_UUID)
    private String id;

    /** 用户ID */
    @TableField("user_id")
    private String userId;

    /** 帖子ID */
    @TableField("content_id")
    private String contentId;

    /** 记录类型: 0=点赞, 1=收藏 */
    @TableField("record_type")
    private Integer recordType;

    @TableField(value = "create_time", fill = FieldFill.INSERT)
    private LocalDateTime createTime;
}
