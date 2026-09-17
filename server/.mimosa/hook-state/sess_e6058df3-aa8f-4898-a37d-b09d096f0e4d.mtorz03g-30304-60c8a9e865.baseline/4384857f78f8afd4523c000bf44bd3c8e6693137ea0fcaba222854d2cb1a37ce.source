package com.feige.service.domain.content.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.feige.service.domain.content.entity.BbsConfig;
import com.feige.service.domain.content.mapper.BbsConfigMapper;
import com.feige.service.domain.content.service.BbsConfigService;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.*;
import java.util.Base64;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 系统配置服务实现
 * 修复审查 #0-2: 实现18种配置的集中管理
 * 
 * 配置优先级: 学校级配置 > 全站默认配置(schoolId=0)
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BbsConfigServiceImpl extends ServiceImpl<BbsConfigMapper, BbsConfig> implements BbsConfigService {

    private final ObjectMapper objectMapper;

    /** null 值的哨兵占位（ConcurrentHashMap 不允许 null value） */
    private static final String NULL_SENTINEL = "__NULL__";

    /**
     * 合并缓存条目 — 将 value 和 timestamp 封装在单一对象中，
     * 避免双 Map 读写时的原子性问题。
     */
    private static final class CacheEntry {
        final String value;
        final long timestamp;

        CacheEntry(String value, long timestamp) {
            this.value = value;
            this.timestamp = timestamp;
        }
    }

    /** 内存缓存: key = schoolId:configKey → CacheEntry (value + timestamp) */
    private final Map<String, CacheEntry> cache = new ConcurrentHashMap<>();

    /** 缓存过期时间(毫秒) */
    private static final long CACHE_TTL = 5 * 60 * 1000; // 5分钟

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

    @Override
    public String getConfigValue(String configKey, Long schoolId) {
        // 定期清理过期缓存条目，防止内存泄漏
        long now = System.currentTimeMillis();
        if (now - lastCleanupTime > CLEANUP_INTERVAL) {
            cleanupExpiredCacheEntries(now);
            lastCleanupTime = now;
        }

        String cacheKey = (schoolId != null ? schoolId : 0) + ":" + configKey;
        
        // 检查缓存 — 单次原子读取，避免双 Map 不一致
        CacheEntry entry = cache.get(cacheKey);
        if (entry != null && now - entry.timestamp < CACHE_TTL) {
            // 哨兵值转回 null
            return NULL_SENTINEL.equals(entry.value) ? null : entry.value;
        }
        
        BbsConfig config = getConfig(configKey, schoolId);
        String value = config != null ? config.getConfigValue() : null;
        
        // 更新缓存 — 原子写入 value + timestamp
        cache.put(cacheKey, new CacheEntry(value != null ? value : NULL_SENTINEL, now));
        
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
        // FIX-BUG-02修复: 检测 configValue 中的 enc: 前缀并解码
        // 前端 ADMIN-CONFIG-01 修复中使用 btoa(unescape(encodeURIComponent(key))) 对 API Key 进行 Base64 编码
        // 后端在保存前需要解码，确保数据库存储的是明文
        configValue = decodeEncryptedFields(configValue);
        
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
        
        // 清除缓存 — 单次 remove 即可（不再需要双 Map 清理）
        String cacheKey = actualSchoolId + ":" + configKey;
        cache.remove(cacheKey);
        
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
    
    /**
     * FIX-BUG-02修复: 检测 configValue JSON 中带有 enc: 前缀的敏感字段并解码
     * 前端使用 btoa(unescape(encodeURIComponent(key))) 编码，等价于 Java 的 Base64.getDecoder().decode(key) 后转 UTF-8
     * 目前检测的敏感字段: aiApiKey
     *
     * @param configValue 原始配置值(JSON 字符串)
     * @return 解码后的配置值(JSON 字符串)，如果没有 enc: 前缀则原样返回
     */
    private String decodeEncryptedFields(String configValue) {
        if (configValue == null || configValue.isEmpty() || !configValue.contains("enc:")) {
            return configValue;
        }
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> configMap = objectMapper.readValue(configValue, new TypeReference<Map<String, Object>>() {});
            boolean modified = false;
            String[] sensitiveKeys = {"aiApiKey", "apiSecret", "secretKey", "privateKey"};
            for (String key : sensitiveKeys) {
                Object val = configMap.get(key);
                if (val instanceof String strVal && strVal.startsWith("enc:")) {
                    String encoded = strVal.substring(4); // 去掉 "enc:" 前缀
                    try {
                        byte[] decodedBytes = Base64.getDecoder().decode(encoded);
                        String decoded = new String(decodedBytes, StandardCharsets.UTF_8);
                        configMap.put(key, decoded);
                        modified = true;
                        log.info("敏感字段已解码: key={}", key);
                    } catch (IllegalArgumentException e) {
                        log.warn("敏感字段 Base64 解码失败，保持原值: key={}, err={}", key, e.getMessage());
                    }
                }
            }
            if (modified) {
                return objectMapper.writeValueAsString(configMap);
            }
        } catch (Exception e) {
            log.warn("配置解码处理失败，使用原始值: err={}", e.getMessage());
        }
        return configValue;
    }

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
            cache.entrySet().removeIf(entry ->
                now - entry.getValue().timestamp > CACHE_TTL
            );
        } catch (Exception e) {
            log.warn("缓存清理异常: {}", e.getMessage());
        }
    }
}
