package com.feige.service.domain.social.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import lombok.experimental.Accessors;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 邀请码抽奖 — 参与者记录
 * 迁移自旧系统云函数 luckDrawSQL 的 luck_draw_man + luck_draw_token 集合
 * 每个参与者有一个邀请码，输入他人邀请码可获得额外抽奖码
 */
@Data @Accessors(chain = true) @TableName("bbs_invite_participant")
public class InviteCodeParticipant implements Serializable {
    @TableId(type = IdType.ASSIGN_ID)
    private String id;

    @TableField("lottery_id")
    private String lotteryId;

    @TableField("user_id")
    private String userId;

    @TableField("invitation_code")
    private String invitationCode; // 用户的专属邀请码

    @TableField("have_invited")
    private Integer haveInvited; // 是否已输入过邀请码: 0=否, 1=是

    @TableField("inviter_user_id")
    private String inviterUserId; // 邀请人的userId

    @TableField("token_count")
    private Integer tokenCount; // 拥有的抽奖码数量

    @TableField("is_winner")
    private Integer isWinner; // 0=未中奖, 1=中奖

    @TableField(value = "create_time", fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(value = "update_time", fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;
}
