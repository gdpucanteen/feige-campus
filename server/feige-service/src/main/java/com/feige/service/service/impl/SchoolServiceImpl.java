package com.feige.service.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.feige.service.entity.School;
import com.feige.service.mapper.SchoolMapper;
import com.feige.service.service.SchoolService;
import lombok.RequiredArgsConstructor;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.List;

/**
 * 学校服务实现
 */
@Service
@RequiredArgsConstructor
public class SchoolServiceImpl extends ServiceImpl<SchoolMapper, School> implements SchoolService {

    @Override
    @Cacheable(value = "schoolList", key = "#appId != null ? #appId : 'default'")
    public List<School> getSchoolList(String appId) {
        LambdaQueryWrapper<School> wrapper = new LambdaQueryWrapper<>();
        if (StringUtils.hasText(appId)) {
            wrapper.eq(School::getAppId, appId);
        }
        wrapper.eq(School::getState, 1);
        return list(wrapper);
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
        return list(wrapper);
    }
}
