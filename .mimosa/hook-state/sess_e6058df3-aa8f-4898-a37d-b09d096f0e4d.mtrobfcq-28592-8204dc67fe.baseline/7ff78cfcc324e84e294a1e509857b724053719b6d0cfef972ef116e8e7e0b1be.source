package com.feige.service.domain.content.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import lombok.experimental.Accessors;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * P1-9: 敏感词实体 — 用于运营化管理敏感词库
 *
 * 分类: political=政治, adult=色情, violence=暴力, spam=广告, privacy=隐私, other=其他
 * 状态: 0=启用, 1=禁用
 */
@Data
@Accessors(chain = true)
@TableName("bbs_sensitive_word")
public class SensitiveWord implements Serializable {

    @TableId(type = IdType.ASSIGN_UUID)
    private String id;

    /** 敏感词 */
    @TableField("word")
    private String word;

    /** 分类 */
    @TableField("category")
    private String category;

    /** 0=启用, 1=禁用 */
    @TableField("state")
    private Integer state;

    @TableField(value = "create_time", fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(value = "update_time", fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;
}
