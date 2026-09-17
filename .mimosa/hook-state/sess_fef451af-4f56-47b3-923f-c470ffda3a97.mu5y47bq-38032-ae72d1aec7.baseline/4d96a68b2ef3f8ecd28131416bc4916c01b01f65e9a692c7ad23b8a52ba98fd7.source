package com.feige.web.controller;

import com.feige.common.exception.BusinessException;
import com.feige.common.result.CommonResult;
import com.feige.common.result.ErrorCode;
import com.feige.service.domain.user.entity.UserAddress;
import com.feige.service.domain.user.service.UserAddressService;
import com.feige.web.security.RateLimit;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * P2-9.2: 收货地址簿
 * 路径: /v1/address/**
 */
@RestController
@RequestMapping("/v1/address")
@RequiredArgsConstructor
@Tag(name = "收货地址", description = "地址簿 CRUD")
public class UserAddressController {

    private final UserAddressService userAddressService;

    @Operation(summary = "我的地址列表（默认地址排前）")
    @GetMapping("/list")
    public CommonResult<List<UserAddress>> list(HttpServletRequest request) {
        String userId = requireUserId(request);
        return CommonResult.ok(userAddressService.listByUser(userId));
    }

    @Operation(summary = "新建地址")
    @PostMapping
    @RateLimit(key = "user", limit = 10, window = 60, name = "address-create")
    public CommonResult<UserAddress> create(
            @RequestParam String contactName,
            @RequestParam String contactPhone,
            @RequestParam String address,
            @RequestParam(defaultValue = "false") boolean isDefault,
            HttpServletRequest request) {
        String userId = requireUserId(request);
        return CommonResult.ok(userAddressService.create(userId, contactName, contactPhone, address, isDefault));
    }

    @Operation(summary = "修改地址")
    @PutMapping("/{id}")
    @RateLimit(key = "user", limit = 10, window = 60, name = "address-update")
    public CommonResult<Void> update(
            @PathVariable String id,
            @RequestParam String contactName,
            @RequestParam String contactPhone,
            @RequestParam String address,
            @RequestParam(defaultValue = "false") boolean isDefault,
            HttpServletRequest request) {
        userAddressService.update(requireUserId(request), id, contactName, contactPhone, address, isDefault);
        return CommonResult.ok();
    }

    @Operation(summary = "删除地址")
    @DeleteMapping("/{id}")
    @RateLimit(key = "user", limit = 10, window = 60, name = "address-delete")
    public CommonResult<Void> delete(@PathVariable String id, HttpServletRequest request) {
        userAddressService.delete(requireUserId(request), id);
        return CommonResult.ok();
    }

    @Operation(summary = "设为默认地址")
    @PutMapping("/{id}/default")
    @RateLimit(key = "user", limit = 10, window = 60, name = "address-default")
    public CommonResult<Void> setDefault(@PathVariable String id, HttpServletRequest request) {
        userAddressService.setDefault(requireUserId(request), id);
        return CommonResult.ok();
    }

    private String requireUserId(HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        if (userId == null) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }
        return userId;
    }
}
