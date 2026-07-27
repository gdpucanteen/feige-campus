package com.feige.service.domain.social.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import lombok.experimental.Accessors;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 盲盒社交 — 用户参与记录
 * 迁移自旧系统云函数 blindBoxSQL 的 blind_box 集合
 */
@Data @Accessors(chain = true) @TableName("bbs_blind_box")
public class BlindBoxRecord implements Serializable {
    @TableId(type = IdType.ASSIGN_ID)
    private String id;

    @TableField("user_id")
    private String userId;

    @TableField("school_id")
    private Integer schoolId;

    @TableField("batch_number")
    private String batchNumber;

    @TableField("sex")
    private String sex; // 男/女

    @TableField("open_count")
    private Integer openCount;

    @TableField("selected_count")
    private Integer selectedCount;

    @TableField("forward_count")
    private Integer forwardCount;

    @TableField("share_count")
    private Integer shareCount;

    @TableField("state")
    private Integer state; // 1=参与中, 0=已退出

    @TableField("nick_name")
    private String nickName;

    @TableField(value = "create_time", fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(value = "update_time", fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;
}
