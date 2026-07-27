package com.feige.service.domain.social.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import lombok.experimental.Accessors;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 盲盒社交 — 拆盒记录
 * 迁移自旧系统云函数 blindBoxSQL 的 unpack_box_records 集合
 */
@Data @Accessors(chain = true) @TableName("bbs_blind_box_unpack")
public class BlindBoxUnpackRecord implements Serializable {
    @TableId(type = IdType.ASSIGN_ID)
    private String id;

    @TableField("user_id")
    private String userId;

    @TableField("select_user_id")
    private String selectUserId;

    @TableField("select_user_nickname")
    private String selectUserNickName;

    @TableField("select_user_head_img")
    private String selectUserHeadImg;

    @TableField("select_user_grade")
    private String selectUserGrade;

    @TableField("select_user_degree")
    private String selectUserDegree;

    @TableField("select_user_institute")
    private String selectUserInstitute;

    @TableField("select_user_declaration")
    private String selectUserDeclaration;

    @TableField("school_id")
    private Integer schoolId;

    @TableField(value = "create_time", fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(value = "update_time", fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;
}
