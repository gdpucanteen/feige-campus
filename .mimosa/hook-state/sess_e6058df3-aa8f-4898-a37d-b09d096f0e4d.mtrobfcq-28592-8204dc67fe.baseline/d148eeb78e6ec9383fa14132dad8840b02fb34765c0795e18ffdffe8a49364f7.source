package com.feige.service.domain.content.service;

import com.baomidou.mybatisplus.extension.service.IService;
import com.feige.service.domain.content.entity.BbsConfig;

import java.util.List;
import java.util.Map;

/**
 * 系统配置服务接口
 * 修复审查 #0-2: 提供统一的配置管理中心
 */
public interface BbsConfigService extends IService<BbsConfig> {

    /**
     * 根据配置键和学校ID获取配置
     */
    BbsConfig getConfig(String configKey, Long schoolId);

    /**
     * 获取配置值（JSON字符串）
     */
    String getConfigValue(String configKey, Long schoolId);

    /**
     * 获取学校所有配置
     */
    List<BbsConfig> getConfigsBySchool(Long schoolId);

    /**
     * 获取配置并解析为Map
     */
    Map<String, Object> getConfigAsMap(String configKey, Long schoolId);

    /**
     * 保存或更新配置
     */
    BbsConfig saveOrUpdateConfig(String configKey, String configValue, Long schoolId, String description);

    /**
     * 获取前端所需的全部配置（合并全站和学校级别）
     */
    Map<String, Object> getAllConfigsForClient(Long schoolId);
}
