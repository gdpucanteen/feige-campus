package com.feige.service.domain.user.entity;

import com.baomidou.mybatisplus.annotation.*;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.feige.common.config.ImageUrlSerializer;
import lombok.Data;
import lombok.experimental.Accessors;
import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * 用户实体 — 对齐原始 bbs_user 表全部字段
 */
@Data
@Accessors(chain = true)
@TableName("bbs_user")
public class User implements Serializable {

    @TableId(value = "userId", type = IdType.ASSIGN_UUID)
    private String userId;

    @TableField("phone")
    @JsonIgnore  // T2.5: 防止加密手机号在API响应中泄露
    private String phone;

    /**
     * 手机号HMAC哈希 — 用于等值查询（不存储明文手机号）
     * 安全修复: RSA加密是非确定性的，无法用于等值查询
     * 使用HMAC-SHA256生成确定性哈希，用于手机号登录查询
     */
    @TableField("phoneHash")
    @JsonIgnore  // T2.5: 防止手机号哈希在API响应中泄露
    private String phoneHash;

    @TableField("password")
    @JsonIgnore  // 安全修复: 防止密码哈希在API响应中泄露
    private String password;

    @TableField("inviter")
    @JsonIgnore  // T2.5: 防止邀请人信息在API响应中泄露
    private String inviter;

    @TableField("stuNum")
    @JsonIgnore  // T2.5: 防止学号在API响应中泄露
    private String stuNum;

    @TableField("sex")
    private int sex;

    @TableField("city")
    private String city;

    @TableField("email")
    @JsonIgnore  // T2.5: 防止邮箱在API响应中泄露
    private String email;

    @TableField("idCardUrl")
    @JsonIgnore  // 安全修复: 防止身份证信息在API响应中泄露
    private String idCardUrl;

    @TableField("nickName")
    private String nickName;

    @TableField("headimgUrl")
    @JsonSerialize(using = ImageUrlSerializer.class)
    private String headimgUrl;

    @TableField("plateNum")
    private int plateNum;

    @TableField("scores")
    private int scores;

    /**
     * P2-8b: 信用分(0-120)，默认80。联动: <50 发帖先审后发、<20 禁止发帖
     * 举报成立 -10、AI 审核驳回 -15；由 UserCreditService 统一调整
     */
    @TableField("creditScore")
    private Integer creditScore;

    /**
     * P2: 官方账号标识（教务/社团/院系），仅 admin 可切换
     */
    @TableField("isOfficial")
    private Integer isOfficial;

    @TableField("schoolId")
    private Integer schoolId;

    @TableField("openId")
    @JsonIgnore  // T2.5: 防止微信openId在API响应中泄露
    private String openId;

    @TableField("unionId")
    @JsonIgnore  // T2.5: 防止微信unionId在API响应中泄露
    private String unionId;

    @TableField("userType")
    private Integer userType;

    /**
     * V3-R1-6: 平台超管显式标记 — 1=平台级超管(跨校租户), 0=普通/校级
     * 迁移 V55 补列 + 存量回填；AuthController 管理员登录按
     * 「isPlatformAdmin 优先、schoolId=0/null 哨兵兜底」解析 JWT role，
     * 哨兵保留为兜底但不再是唯一判定（SecurityUtils.isSuperAdmin 先查 ROLE_SUPER_ADMIN）
     */
    @TableField("isPlatformAdmin")
    private Boolean isPlatformAdmin;

    @TableField("userState")
    private Integer userState;

    @TableField("lastIp")
    @JsonIgnore  // T2.5: 防止IP地址在API响应中泄露
    private String lastIp;

    @TableField("lastLoginTime")
    private LocalDateTime lastLoginTime;

    @TableField("introduction")
    private String introduction;

    @TableField("homepageView")
    private Integer homepageView;

    /** 主页隐藏开关: 0=公开, 1=隐藏（V57，小程序"主页隐私设置"） */
    @TableField("noHomepageView")
    private Integer noHomepageView;

    /** 禁止被关注开关: 0=允许, 1=禁止（V57，关注创建时由服务端强制校验） */
    @TableField("banFollow")
    private Integer banFollow;

    /** 密保问题1（V61，忘记密码免短信校验用；问题明文可回显） */
    @TableField("secQuestion1")
    private String secQuestion1;

    /** 密保答案1（V61，BCrypt 哈希存储，永不回传前端） */
    @TableField("secAnswer1")
    @JsonIgnore  // 密保答案哈希一旦外泄即可离线爆破，而公开的 /user/following/{id} 会连带返回整个实体
    private String secAnswer1;

    /** 密保问题2（V61） */
    @TableField("secQuestion2")
    private String secQuestion2;

    /** 密保答案2（V61，BCrypt 哈希存储，永不回传前端） */
    @TableField("secAnswer2")
    @JsonIgnore  // 同 secAnswer1
    private String secAnswer2;

    /** 用户界面语言偏好，允许值由用户控制器白名单校验。 */
    @TableField("locale")
    private String locale;

    @TableField(value = "createTime", fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    @TableField(value = "updateTime", fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;
}
