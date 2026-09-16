package com.feige.service.domain.user.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.service.domain.user.entity.UserAddress;
import com.feige.service.domain.user.mapper.UserAddressMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

/**
 * P2-9.2: 用户收货地址服务 —— 校园场景地址簿
 * 归属校验：全部操作按 userId 过滤，防越权。
 */
@Slf4j
@Service
public class UserAddressService extends ServiceImpl<UserAddressMapper, UserAddress> {

    /** 地址数量上限，防滥用 */
    private static final int MAX_ADDRESSES = 20;

    public List<UserAddress> listByUser(String userId) {
        return list(new LambdaQueryWrapper<UserAddress>()
                .eq(UserAddress::getUserId, userId)
                .orderByDesc(UserAddress::getIsDefault)
                .orderByDesc(UserAddress::getUpdateTime));
    }

    @Transactional(rollbackFor = Exception.class)
    public UserAddress create(String userId, String contactName, String contactPhone,
                              String address, boolean isDefault) {
        validate(contactName, contactPhone, address);
        Long count = count(new LambdaQueryWrapper<UserAddress>().eq(UserAddress::getUserId, userId));
        if (count >= MAX_ADDRESSES) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "地址数量已达上限");
        }
        if (isDefault) {
            clearDefault(userId);
        } else if (count == 0) {
            isDefault = true; // 首个地址自动设为默认
        }
        UserAddress addr = new UserAddress()
                .setUserId(userId)
                .setContactName(contactName.trim())
                .setContactPhone(contactPhone.trim())
                .setAddress(address.trim())
                .setIsDefault(isDefault ? 1 : 0);
        addr.setCreateTime(LocalDateTime.now());
        addr.setUpdateTime(LocalDateTime.now());
        save(addr);
        return addr;
    }

    @Transactional(rollbackFor = Exception.class)
    public void update(String userId, String id, String contactName, String contactPhone,
                       String address, boolean isDefault) {
        UserAddress addr = requireOwned(userId, id);
        validate(contactName, contactPhone, address);
        if (isDefault) {
            clearDefault(userId);
        }
        addr.setContactName(contactName.trim());
        addr.setContactPhone(contactPhone.trim());
        addr.setAddress(address.trim());
        addr.setIsDefault(isDefault ? 1 : 0);
        addr.setUpdateTime(LocalDateTime.now());
        updateById(addr);
    }

    @Transactional(rollbackFor = Exception.class)
    public void delete(String userId, String id) {
        requireOwned(userId, id);
        removeById(id);
    }

    /** 设为默认地址（原默认取消） */
    @Transactional(rollbackFor = Exception.class)
    public void setDefault(String userId, String id) {
        requireOwned(userId, id);
        update(new LambdaUpdateWrapper<UserAddress>()
                .eq(UserAddress::getUserId, userId)
                .set(UserAddress::getIsDefault, 0));
        update(new LambdaUpdateWrapper<UserAddress>()
                .eq(UserAddress::getId, id)
                .set(UserAddress::getIsDefault, 1));
    }

    private void validate(String contactName, String contactPhone, String address) {
        if (contactName == null || contactName.trim().isEmpty()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "收件人不能为空");
        }
        if (contactPhone == null || !contactPhone.trim().matches("^1[3-9]\\d{9}$")) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "手机号格式不正确");
        }
        if (address == null || address.trim().isEmpty() || address.trim().length() > 200) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "地址不能为空且不超过200字");
        }
    }

    private UserAddress requireOwned(String userId, String id) {
        UserAddress addr = getById(id);
        if (addr == null || !addr.getUserId().equals(userId)) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "地址不存在");
        }
        return addr;
    }

    private void clearDefault(String userId) {
        update(new LambdaUpdateWrapper<UserAddress>()
                .eq(UserAddress::getUserId, userId)
                .eq(UserAddress::getIsDefault, 1)
                .set(UserAddress::getIsDefault, 0));
    }
}
