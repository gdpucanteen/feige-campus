package com.feige.service.domain.user.service;

import com.baomidou.mybatisplus.extension.service.IService;
import com.feige.service.domain.user.entity.School;

import java.util.List;

public interface SchoolService extends IService<School> {

    /**
     * 获取学校列表（按appId过滤）
     */
    List<School> getSchoolList(String appId);

    /**
     * 搜索学校
     */
    List<School> searchSchool(String appId, String keyword);
}
