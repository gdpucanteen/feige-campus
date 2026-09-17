package com.feige.service.templates;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 模板示例实体 — 仅用于 {@link ControllerTemplate} 和 {@link ServiceTemplate} 引用
 * 实际使用时替换为你的业务实体
 */
@Data
@TableName("template")
public class Template implements Serializable {

    @TableId(type = IdType.ASSIGN_ID)
    private String id;

    private String name;

    private String userId;

    private LocalDateTime createTime;

    private LocalDateTime updateTime;
}
