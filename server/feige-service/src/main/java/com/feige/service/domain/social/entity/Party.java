package com.feige.service.domain.social.entity;

import com.baomidou.mybatisplus.annotation.*;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;
import lombok.experimental.Accessors;
import java.io.Serializable;
import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 组局活动实体 ??对齐原始 bbs_party 表结??
 */
@Data
@Accessors(chain = true)
@TableName("bbs_party")
public class Party implements Serializable {

    @TableId(value = "id", type = IdType.AUTO)
    private Integer id;

    @TableField("school_id")
    private Integer schoolId;

    @TableField("user_id")
    private String userId;

    @TableField("title")
    @NotBlank(message = "活动标题不能为空")
    @Size(max = 100, message = "活动标题不能超过100字")
    private String title;

    @TableField("kind_id")
    private Integer kindId;

    @TableField("detail")
    @NotBlank(message = "活动详情不能为空")
    @Size(max = 5000, message = "活动详情不能超过5000字")
    private String detail;

    @TableField("time")
    private LocalDateTime time;

    @TableField("is_official")
    private Integer isOfficial;

    @TableField("num")
    private Integer num;

    @TableField("num_join")
    private Integer numJoin;

    @TableField("man_num")
    private Integer manNum;

    @TableField("woman_num")
    private Integer womanNum;

    @TableField("address")
    private String address;

    @TableField("lat")
    private String lat;

    @TableField("lng")
    private String lng;

    @TableField("sex_id")
    private Integer sexId;

    @TableField("sex_type")
    private String sexType;

    @TableField("price")
    private BigDecimal price;

    @TableField("pay_type")
    private String payType;

    @TableField("status")
    private Integer status;

    @TableField("images")
    private String images;

    @TableField(value = "create_time", fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(value = "update_time", fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;

    @TableLogic
    @TableField(value = "deleted")
    private Integer deleted;
}
