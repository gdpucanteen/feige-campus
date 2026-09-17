package com.feige.service.domain.social.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import lombok.experimental.Accessors;
import java.io.Serializable;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 抽奖活动实体 ??对齐原始 bbs_lottery_activity ??
 */
@Data
@Accessors(chain = true)
@TableName("bbs_lottery_activity")
public class LotteryActivity implements Serializable {

    @TableId(value = "lottery_id", type = IdType.ASSIGN_UUID)
    private String lotteryId;

    @TableField("content_id")
    private String contentId;

    @TableField("school_id")
    private Integer schoolId;

    @TableField("user_id")
    private String userId;

    @TableField("title")
    private String title;

    @TableField("description")
    private String description;

    @TableField("join_condition")
    private String joinCondition;

    @TableField("min_participants")
    private Integer minParticipants;

    @TableField("deadline")
    private LocalDateTime deadline;

    @TableField("draw_time")
    private LocalDateTime drawTime;

    @TableField("state")
    private Integer state;

    @TableField("current_participants")
    private Integer currentParticipants;

    @TableField("total_winner_count")
    private Integer totalWinnerCount;

    @TableField("auto_comment_text")
    private String autoCommentText;

    @TableField("share_popup_text")
    private String sharePopupText;

    @TableField(value = "create_time", fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(value = "update_time", fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;

    @TableField(exist = false)
    private List<LotteryPrize> prizes;

    @TableLogic
    @TableField(value = "deleted")
    private Integer deleted;
}
