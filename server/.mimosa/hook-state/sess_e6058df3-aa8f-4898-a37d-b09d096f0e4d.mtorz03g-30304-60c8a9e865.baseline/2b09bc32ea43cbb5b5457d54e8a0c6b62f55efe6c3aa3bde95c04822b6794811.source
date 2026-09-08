package com.feige.service.domain.social.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import lombok.experimental.Accessors;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 七日情侣 — 配对记录
 * 迁移自旧系统云函数 sevenDayCoupleSQL 的 seven_day_couple 集合
 */
@Data @Accessors(chain = true) @TableName("bbs_seven_day_couple")
public class SevenDayCouple implements Serializable {
    @TableId(type = IdType.ASSIGN_ID)
    private String id;

    @TableField("school_id")
    private Integer schoolId;

    @TableField("batch_num")
    private String batchNum;

    @TableField("boy_user_id")
    private String boyUserId;

    @TableField("boy_nickname")
    private String boyNickname;

    @TableField("girl_user_id")
    private String girlUserId;

    @TableField("girl_nickname")
    private String girlNickname;

    @TableField("couple_name")
    private String coupleName; // 空或1(提前配对标记)

    @TableField("square_pair")
    private Integer squarePair; // 1=心动广场配对, null=系统配对

    @TableField(value = "create_time", fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(value = "update_time", fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;
}
