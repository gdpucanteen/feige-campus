package com.feige.api.client;

import com.feige.api.dto.UserDTO;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.List;

/**
 * Auth 服务 Feign 客户端 — 供其他微服务调用
 */
@FeignClient(name = "feige-auth-service", path = "/api/internal")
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
