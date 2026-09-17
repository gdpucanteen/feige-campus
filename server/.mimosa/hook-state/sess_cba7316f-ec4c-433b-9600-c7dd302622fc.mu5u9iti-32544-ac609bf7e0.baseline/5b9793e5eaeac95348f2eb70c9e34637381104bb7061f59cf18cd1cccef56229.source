package com.feige.service.domain.operation.entity;

import com.baomidou.mybatisplus.annotation.*;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.experimental.Accessors;

import java.time.LocalDateTime;

/**
 * 公告实体 — ARCH-008: 独立公告表，不再复用 SignUpActivity 表
 * 
 * 支持:
 * - 按学校/全局发布公告
 * - 草稿/已发布状态管理
 * - 按类型分类（1=系统公告 2=活动公告 3=维护通知）
 */
@Data
@Accessors(chain = true)
@TableName("bbs_announcement")
public class Announcement {

    @TableId(value = "id", type = IdType.ASSIGN_UUID)
    @Schema(description = "主键ID")
    private String id;

    @Schema(description = "标题")
    private String title;

    @Schema(description = "内容")
    private String content;

    @Schema(description = "公告类型: 1=系统公告 2=活动公告 3=维护通知")
    private Integer type;

    /**
     * R07-BUG-1修复: bbs_announcement 表 DDL 列名为 camelCase（docker/mysql/init/05_announcement_migration.sql
     * 与 db/migration/V20__sync_init_scripts.sql 两处一致），而 MyBatis-Plus 全局 table-underline=true
     * 会把无 @TableField 的属性派生为蛇形列名（school_id 等），导致 INSERT/SELECT/WHERE 引用不存在的列，
     * 公告模块所有 SQL 运行时报错。此处显式声明列名与 DDL 对齐（以 DB 为准）。
     */
    @Schema(description = "学校ID，0=全局公告")
    @TableField("schoolId")
    private Integer schoolId;

    @Schema(description = "状态: 0=草稿 1=已发布 2=已下架")
    private Integer state;

    @Schema(description = "排序权重，越大越靠前")
    @TableField("sortWeight")
    private Integer sortWeight;

    /**
     * 收尾修复: V32__r02_r03_r06_r07_ddl_followups.sql 已为 bbs_announcement 增加
     * imageUrl 列（camelCase，与该表现有列命名一致），此处恢复为真实映射。
     */
    @TableField("imageUrl")
    @Schema(description = "公告配图URL")
    private String imageUrl;

    @Schema(description = "创建人ID")
    @TableField("createBy")
    private String createBy;

    @TableField(value = "createTime", fill = FieldFill.INSERT)
    @Schema(description = "创建时间")
    private LocalDateTime createTime;

    @TableField(value = "updateTime", fill = FieldFill.INSERT_UPDATE)
    @Schema(description = "更新时间")
    private LocalDateTime updateTime;

    @TableLogic
    @TableField(value = "deleted", fill = FieldFill.INSERT)
    @Schema(description = "逻辑删除: 0-未删除, 1-已删除")
    private Integer deleted;
}
