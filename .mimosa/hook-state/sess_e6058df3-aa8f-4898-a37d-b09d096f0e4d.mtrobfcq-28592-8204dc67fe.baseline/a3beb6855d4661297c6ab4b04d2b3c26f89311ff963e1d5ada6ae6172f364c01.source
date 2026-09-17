package com.feige.service.domain.social.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import lombok.experimental.Accessors;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 抽奖参与记录实体 ??对齐原始 bbs_lottery_participant ??
 */
@Data
@Accessors(chain = true)
@TableName("bbs_lottery_participant")
public class LotteryParticipant implements Serializable {

    @TableId(value = "id", type = IdType.ASSIGN_UUID)
    private String id;

    @TableField("lottery_id")
    private String lotteryId;

    @TableField("content_id")
    private String contentId;

    @TableField("user_id")
    private String userId;

    @TableField("school_id")
    private Integer schoolId;

    @TableField("is_winner")
    private Integer isWinner;

    @TableField("prize_id")
    private String prizeId;

    @TableField("prize_level")
    private Integer prizeLevel;

    @TableField("prize_claimed")
    private Integer prizeClaimed;

    @TableField(value = "participate_time", fill = FieldFill.INSERT)
    private LocalDateTime participateTime;

    @TableField("win_time")
    private LocalDateTime winTime;

    @TableLogic
    @TableField(value = "deleted")
    private Integer deleted;
}
