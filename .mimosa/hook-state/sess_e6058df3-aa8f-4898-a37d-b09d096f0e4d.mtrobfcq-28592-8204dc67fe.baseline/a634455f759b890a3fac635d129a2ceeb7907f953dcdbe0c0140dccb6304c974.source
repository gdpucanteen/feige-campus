package com.feige.common.api.client;

import com.feige.common.api.dto.UserDTO;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.List;

/**
 * Auth 服务内部接口 — 供同应用内其他模块调用
 *
 * 架构瘦身: 从 feige-api Feign 客户端迁移为普通接口，
 * 单体架构下 Controller 直接实现此接口，无需 Feign 远程调用。
 */
public interface AuthInternalClient {

    /**
     * 根据 ID 获取用户信息
     */
    @GetMapping("/users/{userId}")
    UserDTO getUserById(@PathVariable("userId") String userId);

    /**
     * 批量获取用户信息
     */
    @GetMapping("/users/batch")
    List<UserDTO> batchGetUsers(@RequestParam("userIds") List<String> userIds);

    /**
     * 验证 Token 有效性
     */
    @GetMapping("/auth/verify")
    Boolean verifyToken(@RequestParam("token") String token);

    /**
     * 获取用户 VIP 等级
     */
    @GetMapping("/users/{userId}/vip-level")
    Integer getVipLevel(@PathVariable("userId") String userId);
}
