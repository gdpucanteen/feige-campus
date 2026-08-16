package com.feige.service.domain.social.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import lombok.experimental.Accessors;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 七日情侣 — 报名人员
 * 迁移自旧系统云函数 sevenDayCoupleSQL 的 seven_day_person 集合
 */
@Data @Accessors(chain = true) @TableName("bbs_seven_day_person")
public class SevenDayPerson implements Serializable {
    @TableId(type = IdType.ASSIGN_ID)
    private String id;

    @TableField("user_id")
    private String userId;

    @TableField("school_id")
    private Integer schoolId;

    @TableField("batch_num")
    private String batchNum;

    @TableField("sex")
    private String sex; // 男/女

    @TableField("education")
    private String education; // 本科/硕士/博士

    @TableField("nickname")
    private String nickname;

    @TableField("square_state")
    private Integer squareState; // 1=在广场, 0=已退出

    @TableField("square_pair_state")
    private Integer squarePairState; // 1=已配对, 0=未配对

    @TableField("square_like_num")
    private Integer squareLikeNum; // 已使用心动次数

    @TableField("square_popup_state")
    private Integer squarePopupState; // 弹窗状态

    @TableField(value = "create_time", fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(value = "update_time", fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;
}
