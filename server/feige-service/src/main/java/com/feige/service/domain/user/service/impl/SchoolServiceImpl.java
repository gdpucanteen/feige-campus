package com.feige.service.domain.user.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.feige.service.config.SchoolEncryptConfig;
import com.feige.service.domain.user.entity.School;
import com.feige.service.domain.user.mapper.SchoolMapper;
import com.feige.service.domain.user.service.SchoolService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.List;

/**
 * 学校服务实现
 * #179修复: AppSecret 从 School 表查询后解密使用
 * 审查修复: save/update 时对 appSecret 加密写入，管理端列表脱敏
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class SchoolServiceImpl extends ServiceImpl<SchoolMapper, School> implements SchoolService {

    private final SchoolEncryptConfig schoolEncryptConfig;

    @Override
    @Cacheable(value = "schoolList", key = "#appId != null ? #appId : 'default'")
    public List<School> getSchoolList(String appId) {
        LambdaQueryWrapper<School> wrapper = new LambdaQueryWrapper<>();
        if (StringUtils.hasText(appId)) {
            wrapper.eq(School::getAppId, appId);
        }
        wrapper.eq(School::getState, 1);
        List<School> schools = list(wrapper);
        // #179修复: 解密 appSecret
        decryptAppSecrets(schools);
        return schools;
    }

    @Override
    @Cacheable(value = "schoolSearch", key = "(#appId != null ? #appId : 'default') + ':' + (#keyword != null ? #keyword : '')")
    public List<School> searchSchool(String appId, String keyword) {
        LambdaQueryWrapper<School> wrapper = new LambdaQueryWrapper<>();
        if (StringUtils.hasText(appId)) {
            wrapper.eq(School::getAppId, appId);
        }
        if (StringUtils.hasText(keyword)) {
            wrapper.like(School::getSchoolName, keyword);
        }
        wrapper.eq(School::getState, 1);
        List<School> schools = list(wrapper);
        // #179修复: 解密 appSecret
        decryptAppSecrets(schools);
        return schools;
    }

    /**
     * #179修复: 保存学校时加密 appSecret
     * 审查修复: 原始代码直接调用 save(school)，appSecret 明文入库
     */
    @Override
    public boolean save(School school) {
        if (school != null && StringUtils.hasText(school.getAppSecret())) {
            school.setAppSecret(schoolEncryptConfig.encrypt(school.getAppSecret()));
        }
        return super.save(school);
    }

    /**
     * #179修复: 更新学校时加密 appSecret
     * 审查修复: 原始代码直接调用 updateById(school)，appSecret 明文入库
     */
    @Override
    public boolean updateById(School school) {
        if (school != null && StringUtils.hasText(school.getAppSecret())) {
            // 如果传入的值不是 ENC: 开头（即不是已加密的值），则加密
            String appSecret = school.getAppSecret();
            if (!appSecret.startsWith("ENC:")) {
                school.setAppSecret(schoolEncryptConfig.encrypt(appSecret));
            }
        }
        return super.updateById(school);
    }

    /**
     * #179修复: 解密 School 列表中的 appSecret 字段
     * 向后兼容：如未启用加密或数据为明文，decrypt 方法返回原文
     */
    private void decryptAppSecrets(List<School> schools) {
        if (schools == null || schools.isEmpty()) {
            return;
        }
        for (School school : schools) {
            String decrypted = schoolEncryptConfig.decrypt(school.getAppSecret());
            school.setAppSecret(decrypted);
        }
    }
}
