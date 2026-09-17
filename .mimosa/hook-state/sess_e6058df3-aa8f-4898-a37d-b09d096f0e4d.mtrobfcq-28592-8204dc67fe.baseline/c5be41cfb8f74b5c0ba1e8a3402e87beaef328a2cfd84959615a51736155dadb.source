package com.feige.service.domain.social.entity;

import com.baomidou.mybatisplus.annotation.*;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.feige.common.config.ImageUrlSerializer;
import lombok.Data;
import lombok.experimental.Accessors;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 抽奖奖项实体 ??对齐原始 bbs_lottery_prize ??
 */
@Data
@Accessors(chain = true)
@TableName("bbs_lottery_prize")
public class LotteryPrize implements Serializable {

    @TableId(value = "prize_id", type = IdType.ASSIGN_UUID)
    private String prizeId;

    @TableField("lottery_id")
    private String lotteryId;

    @TableField("content_id")
    private String contentId;

    @TableField("school_id")
    private Integer schoolId;

    @TableField("prize_level")
    private Integer prizeLevel;

    @TableField("prize_name")
    private String prizeName;

    @TableField("prize_desc")
    private String prizeDesc;

    @TableField("prize_image")
    @JsonSerialize(using = ImageUrlSerializer.class)
    private String prizeImage;

    @TableField("winner_count")
    private Integer winnerCount;

    @TableField("current_winner_count")
    private Integer currentWinnerCount;

    @TableField("sort_order")
    private Integer sortOrder;

    @TableField(value = "create_time", fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(value = "update_time", fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;

    @TableLogic
    @TableField(value = "deleted")
    private Integer deleted;
}
