package com.feige.api.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

/**
 * 用户信息 DTO — 跨服务共享
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class UserDTO implements Serializable {
    private String id;
    private String username;
    private String nickname;
    private String avatar;
    private String openId;
    private String phone;
    private Integer schoolId;
    private String schoolName;
    private Integer vipLevel;
    private Integer userType; // 0=普通用户, 1=管理员
    private Integer status; // 0=正常, 1=封禁, 2=禁言
}
