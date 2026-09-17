package com.feige.service.domain.social.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import lombok.experimental.Accessors;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 邀请码抽奖 — 迁移自旧系统云函数 luckDrawSQL
 * 原云函数使用 luck_draw / luck_draw_man / luck_draw_token 三个集合
 * 新系统合并为 InviteCodeLottery + InviteCodeParticipant 两张表
 */
@Data @Accessors(chain = true) @TableName("bbs_invite_lottery")
public class InviteCodeLottery implements Serializable {
    @TableId(type = IdType.ASSIGN_ID)
    private String id;

    @TableField("school_id")
    private Integer schoolId;

    @TableField("title")
    private String title;

    @TableField("description")
    private String description;

    @TableField("state")
    private Integer state; // 1=进行中, 0=已结束

    @TableField("draw_time")
    private LocalDateTime drawTime;

    @TableField("creator_id")
    private String creatorId;

    @TableField(value = "create_time", fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(value = "update_time", fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;
}
