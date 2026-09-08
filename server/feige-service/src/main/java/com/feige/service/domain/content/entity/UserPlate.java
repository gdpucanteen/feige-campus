package com.feige.service.domain.content.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import lombok.experimental.Accessors;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 用户板块关注关系实体 — 对齐 V32 迁移 bbs_userplate 表
 * <p>
 * 列: id VARCHAR(32) PK / user_id / plate_id / school_id / create_time / update_time，
 * 唯一键 uk_userplate_user_plate(user_id, plate_id)。
 * 收尾修复(r02 BUG-16): 板块关注关系从 Redis-only 落库，Redis Set 降级为缓存。
 */
@Data
@Accessors(chain = true)
@TableName("bbs_userplate")
public class UserPlate implements Serializable {

    @TableId(type = IdType.ASSIGN_UUID)
    private String id;

    /** 用户ID（snake_case 列，显式声明防 table-underline 派生错误由下划线风格兜底） */
    @TableField("user_id")
    private String userId;

    /** 板块ID（bbs_plate.plateId 业务主键） */
    @TableField("plate_id")
    private String plateId;

    /** 学校ID（关注发生时所属学校，冗余便于按校统计） */
    @TableField("school_id")
    private Integer schoolId;

    @TableField(value = "create_time", fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(value = "update_time", fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;
}
