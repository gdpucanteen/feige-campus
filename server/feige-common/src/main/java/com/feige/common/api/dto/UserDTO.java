package com.feige.common.api.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

/**
 * 用户信息 DTO — 内部 API 共享
 *
 * 架构瘦身: 从 feige-api 模块迁移至 feige-common，
 * 移除微服务 Feign 客户端依赖，单体架构直接使用接口约定。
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
    private Integer userType;
    private Integer status;
}
