package com.feige.web.controller.internal;

import com.feige.common.api.client.AuthInternalClient;
import com.feige.common.api.dto.UserDTO;
import com.feige.common.security.JwtUtils;
import com.feige.service.domain.user.entity.User;
import com.feige.service.domain.user.service.UserService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

import java.util.ArrayList;
import java.util.List;

/**
 * Auth 服务内部 API — 供同应用内其他模块调用
 * 路径前缀: /api/internal
 */
@Slf4j
@RestController
@RequestMapping("/api/internal")
@RequiredArgsConstructor
public class AuthInternalController implements AuthInternalClient {

    private final UserService userService;
    private final JwtUtils jwtUtils;

    @Override
    @GetMapping("/users/{userId}")
    public UserDTO getUserById(@PathVariable("userId") String userId) {
        User user = userService.getById(userId);
        if (user == null) return null;
        return toDTO(user);
    }

    @Override
    @GetMapping("/users/batch")
    public List<UserDTO> batchGetUsers(@RequestParam("userIds") List<String> userIds) {
        List<User> users = userService.listByIds(userIds);
        List<UserDTO> result = new ArrayList<>();
        for (User u : users) {
            result.add(toDTO(u));
        }
        return result;
    }

    @Override
    @GetMapping("/auth/verify")
    public Boolean verifyToken(@RequestParam("token") String token) {
        // SVC-PAYINT-01修复: 实际验证 JWT 而非仅检查非空
        // 单体模式下 JWT 过滤器已验证请求，但内部调用可能绕过过滤器
        if (token == null || token.isEmpty()) {
            return false;
        }
        try {
            // SVC-PAYINT-01修复: 使用 JwtUtils 实际验证 JWT 签名
            return jwtUtils.isValid(token);
        } catch (Exception e) {
            log.warn("内部认证接口 verifyToken 失败: {}", e.getMessage());
            return false;
        }
    }

    @Override
    @GetMapping("/users/{userId}/vip-level")
    public Integer getVipLevel(@PathVariable("userId") String userId) {
        User user = userService.getById(userId);
        if (user == null) return 0;
        // User 实体没有 vipLevel 字段，通过 scores 推断 VIP 等级
        // VIP 等级规则: scores >= 10000 → 3, >= 5000 → 2, >= 1000 → 1, else 0
        int scores = user.getScores();
        if (scores >= 10000) return 3;
        if (scores >= 5000) return 2;
        if (scores >= 1000) return 1;
        return 0;
    }

    private UserDTO toDTO(User user) {
        UserDTO dto = new UserDTO();
        dto.setId(user.getUserId());
        dto.setNickname(user.getNickName());
        dto.setAvatar(user.getHeadimgUrl());
        dto.setPhone(user.getPhone());
        dto.setSchoolId(user.getSchoolId());
        dto.setOpenId(user.getOpenId());
        dto.setUserType(user.getUserType());
        dto.setStatus(user.getUserState());
        return dto;
    }
}
