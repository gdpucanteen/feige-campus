package com.feige.service.domain.operation.entity;

import com.baomidou.mybatisplus.annotation.*;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.feige.common.config.ImageUrlSerializer;
import lombok.Data;
import lombok.experimental.Accessors;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 广告实体 — 对齐原始 bbs_adv 表 (snake_case列名)
 */
@Data
@Accessors(chain = true)
@TableName("bbs_adv")
public class Advertisement implements Serializable {

    @TableId(value = "id", type = IdType.ASSIGN_UUID)
    private String id;

    @TableField("kind")
    private int kind;

    /**
     * R07-BUG-4修复: int → Integer，使"未提供(null)"与"显式 0"可区分，
     * adminUpdateAdv 才能实现 null 才覆盖的语义（编辑保存不再强制改状态）。
     * 语义: 1=正常/上线，0=下架（C 端 getAdvList 以 adv_state=1 作为对外可见条件）。
     */
    @TableField("adv_state")
    private Integer advState;

    @TableField("show_position")
    private String showPosition;

    @TableField("image_urls")
    @JsonSerialize(using = ImageUrlSerializer.class)
    private String imageUrls;

    @TableField("title")
    private String title;

    @TableField("content")
    private String content;

    @TableField("school_id")
    private int schoolId;

    /** R07-BUG-4修复: int → Integer（见 advState 说明） */
    @TableField("adv_order")
    private Integer advOrder;

    /** R07-BUG-4修复: int → Integer（见 advState 说明） */
    @TableField("is_show")
    private Integer isShow;

    /**
     * R07-BUG-4修复: 管理端前端 ad-manage.vue 使用 linkUrl 字段，当前表无对应列（新增列属 DDL 需求，待主控处理）。
     * 先以非表字段形式补齐 JSON 契约（读侧恒为 null），后续 DDL 落列后改为真实映射。
     */
    @TableField(exist = false)
    private String linkUrl;

    @TableField(value = "create_time", fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(value = "update_time", fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;

    // ==================== R07-BUG-4: 管理端前端字段别名（ad-manage.vue 实际读取/提交字段） ====================
    // 前端契约: imageUrl / linkUrl / sort / state；后端存储字段: imageUrls / -(linkUrl) / advOrder / advState。
    // 别名以 getter/setter 形式补齐，使管理端列表与编辑回显可直接工作；写入映射待 feige-web AdvDTO 对齐（待主控处理）。

    /** 管理端前端字段: 返回第一张图片 URL（imageUrls 为逗号分隔的多图存储） */
    public String getImageUrl() {
        if (imageUrls == null || imageUrls.isBlank()) {
            return imageUrls;
        }
        String s = imageUrls.trim();
        if (s.startsWith("[")) s = s.substring(1);
        if (s.endsWith("]")) s = s.substring(0, s.length() - 1);
        int comma = s.indexOf(',');
        String first = comma >= 0 ? s.substring(0, comma) : s;
        return first.replace("\"", "").trim();
    }

    /** 管理端前端字段: 单图写入映射到 imageUrls 存储 */
    public Advertisement setImageUrl(String imageUrl) {
        this.imageUrls = imageUrl;
        return this;
    }

    public Advertisement setLinkUrl(String linkUrl) {
        this.linkUrl = linkUrl;
        return this;
    }

    /** 管理端前端字段: 排序别名 */
    public Integer getSort() {
        return advOrder;
    }

    public Advertisement setSort(Integer sort) {
        this.advOrder = sort;
        return this;
    }

    /** 管理端前端字段: 上下架状态别名（1=启用 0=禁用，与 adv_state 同义） */
    public Integer getState() {
        return advState;
    }

    public Advertisement setState(Integer state) {
        this.advState = state;
        return this;
    }
}
