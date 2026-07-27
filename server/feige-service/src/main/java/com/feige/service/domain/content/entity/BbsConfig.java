package com.feige.service.domain.content.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import lombok.experimental.Accessors;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 系统配置中心实体
 * 修复审查 #0-2: 从空壳补全为完整的配置管理系统
 * 管理18种配置: firstPage/addTopic/alumniOnly/chatGPT/Adv/QRCode/blindBox/clockIn/
 * courseSelection/sevenDayCouple/groupShopping/joinGroupChat/annualSummary/
 * urlLink/AppOnLaunch/pageMask 等
 */
@Data @Accessors(chain = true) @TableName("bbs_bbsconfig")
public class BbsConfig implements Serializable {
    @TableId(type = IdType.ASSIGN_ID)
    private String id;
    
    /** 学校ID (0=全站通用) */
    @TableField("school_id")
    private Long schoolId;
    
    /** 配置键 (如 firstPage, addTopic, chatGPT 等) */
    @TableField("config_key")
    private String configKey;
    
    /** 配置值 (JSON格式，存储复杂配置) */
    @TableField("config_value")
    private String configValue;
    
    /** 配置描述 */
    @TableField("description")
    private String description;
    
    @TableField(value = "create_time", fill = FieldFill.INSERT)
    private LocalDateTime createTime;
    
    @TableField(value = "update_time", fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;
}
