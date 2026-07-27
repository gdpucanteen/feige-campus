package com.feige.service.domain.content.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.feige.service.domain.content.entity.BbsConfig;
import com.feige.service.domain.content.mapper.BbsConfigMapper;
import com.feige.service.domain.content.service.BbsConfigService;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 系统配置服务实现
 * 修复审查 #0-2: 实现18种配置的集中管理
 * 
 * 配置优先级: 学校级配置 > 全站默认配置(schoolId=0)
 */
@Slf4j
@Service
public class BbsConfigServiceImpl extends ServiceImpl<BbsConfigMapper, BbsConfig> implements BbsConfigService {

    private final ObjectMapper objectMapper = new ObjectMapper();
    
    /** 内存缓存: key = schoolId:configKey → configValue */
    private final Map<String, String> cache = new ConcurrentHashMap<>();

    /** 缓存过期时间(毫秒) */
    private static final long CACHE_TTL = 5 * 60 * 1000; // 5分钟
    private final Map<String, Long> cacheTimestamps = new ConcurrentHashMap<>();

    /** 上次清理时间 */
    private volatile long lastCleanupTime = 0;
    /** 清理间隔 — 每10分钟清理一次过期条目，防止内存泄漏 */
    private static final long CLEANUP_INTERVAL = 10 * 60 * 1000;

    @Override
    public BbsConfig getConfig(String configKey, Long schoolId) {
        // 先查学校级配置
        BbsConfig config = getOne(new LambdaQueryWrapper<BbsConfig>()
                .eq(BbsConfig::getConfigKey, configKey)
                .eq(BbsConfig::getSchoolId, schoolId != null ? schoolId : 0), false);
        
        // 如果没有学校级配置，查全站默认
        if (config == null && schoolId != null && schoolId != 0) {
            config = getOne(new LambdaQueryWrapper<BbsConfig>()
                    .eq(BbsConfig::getConfigKey, configKey)
                    .eq(BbsConfig::getSchoolId, 0), false);
        }
        return config;
    }

    /** null 值的哨兵占位（ConcurrentHashMap 不允许 null value） */
    private static final String NULL_SENTINEL = "__NULL__";

    @Override
    public String getConfigValue(String configKey, Long schoolId) {
        // 定期清理过期缓存条目，防止内存泄漏
        long now = System.currentTimeMillis();
        if (now - lastCleanupTime > CLEANUP_INTERVAL) {
            cleanupExpiredCacheEntries(now);
            lastCleanupTime = now;
        }

        String cacheKey = (schoolId != null ? schoolId : 0) + ":" + configKey;
        
        // 检查缓存
        Long cachedAt = cacheTimestamps.get(cacheKey);
        if (cachedAt != null && now - cachedAt < CACHE_TTL) {
            String cachedValue = cache.get(cacheKey);
            // 哨兵值转回 null
            return NULL_SENTINEL.equals(cachedValue) ? null : cachedValue;
        }
        
        BbsConfig config = getConfig(configKey, schoolId);
        String value = config != null ? config.getConfigValue() : null;
        
        // 更新缓存 (修复: ConcurrentHashMap 不允许 null value，用哨兵占位)
        cache.put(cacheKey, value != null ? value : NULL_SENTINEL);
        cacheTimestamps.put(cacheKey, now);
        
        return value;
    }

    @Override
    public List<BbsConfig> getConfigsBySchool(Long schoolId) {
        return list(new LambdaQueryWrapper<BbsConfig>()
                .eq(BbsConfig::getSchoolId, schoolId != null ? schoolId : 0)
                .orderByAsc(BbsConfig::getConfigKey));
    }

    @Override
    public Map<String, Object> getConfigAsMap(String configKey, Long schoolId) {
        String value = getConfigValue(configKey, schoolId);
        if (value == null || value.isEmpty()) {
            return Collections.emptyMap();
        }
        try {
            return objectMapper.readValue(value, new TypeReference<Map<String, Object>>() {});
        } catch (Exception e) {
            log.warn("配置解析失败: key={}, value={}, err={}", configKey, value, e.getMessage());
            return Collections.emptyMap();
        }
    }

    @Override
    public BbsConfig saveOrUpdateConfig(String configKey, String configValue, Long schoolId, String description) {
        Long actualSchoolId = schoolId != null ? schoolId : 0;
        
        BbsConfig existing = getOne(new LambdaQueryWrapper<BbsConfig>()
                .eq(BbsConfig::getConfigKey, configKey)
                .eq(BbsConfig::getSchoolId, actualSchoolId), false);
        
        if (existing != null) {
            existing.setConfigValue(configValue);
            if (description != null) existing.setDescription(description);
            existing.setUpdateTime(LocalDateTime.now());
            updateById(existing);
        } else {
            existing = new BbsConfig();
            existing.setSchoolId(actualSchoolId);
            existing.setConfigKey(configKey);
            existing.setConfigValue(configValue);
            existing.setDescription(description);
            existing.setCreateTime(LocalDateTime.now());
            existing.setUpdateTime(LocalDateTime.now());
            save(existing);
        }
        
        // 清除缓存
        String cacheKey = actualSchoolId + ":" + configKey;
        cache.remove(cacheKey);
        cacheTimestamps.remove(cacheKey);
        
        log.info("配置已更新: key={}, schoolId={}", configKey, actualSchoolId);
        return existing;
    }

    @Override
    public Map<String, Object> getAllConfigsForClient(Long schoolId) {
        Map<String, Object> result = new HashMap<>();
        
        // 1. 获取全站默认配置
        List<BbsConfig> globalConfigs = list(new LambdaQueryWrapper<BbsConfig>()
                .eq(BbsConfig::getSchoolId, 0));
        for (BbsConfig c : globalConfigs) {
            result.put(c.getConfigKey(), parseJsonConfig(c.getConfigValue()));
        }
        
        // 2. 获取学校级配置（覆盖默认）
        if (schoolId != null && schoolId != 0) {
            List<BbsConfig> schoolConfigs = list(new LambdaQueryWrapper<BbsConfig>()
                    .eq(BbsConfig::getSchoolId, schoolId));
            for (BbsConfig c : schoolConfigs) {
                result.put(c.getConfigKey(), parseJsonConfig(c.getConfigValue()));
            }
        }
        
        return result;
    }
    
    @SuppressWarnings("unchecked")
    private Object parseJsonConfig(String value) {
        if (value == null || value.isEmpty()) return null;
        try {
            return objectMapper.readValue(value, Object.class);
        } catch (Exception e) {
            return value; // 返回原始字符串
        }
    }

    /**
     * 清理过期的缓存条目，防止内存泄漏
     */
    private void cleanupExpiredCacheEntries(long now) {
        try {
            // 遍历时间戳Map，移除过期条目
            cacheTimestamps.entrySet().removeIf(entry -> {
                if (now - entry.getValue() > CACHE_TTL) {
                    cache.remove(entry.getKey());
                    return true;
                }
                return false;
            });
        } catch (Exception e) {
            log.warn("缓存清理异常: {}", e.getMessage());
        }
    }
}
