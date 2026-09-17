package com.feige.service.domain.operation.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.service.domain.operation.entity.PageTemplate;
import com.feige.service.domain.operation.mapper.PageTemplateMapper;
import com.feige.service.domain.operation.service.PageTemplateService;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.List;
import java.util.concurrent.TimeUnit;

@Service
@RequiredArgsConstructor
@Slf4j
public class PageTemplateServiceImpl extends ServiceImpl<PageTemplateMapper, PageTemplate> implements PageTemplateService {

    private final StringRedisTemplate stringRedisTemplate;
    private final ObjectMapper objectMapper;

    private static final String REDIS_KEY_PREFIX = "page:template:";

    @Override
    public List<PageTemplate> listAll() {
        return this.list(new LambdaQueryWrapper<PageTemplate>()
                .orderByDesc(PageTemplate::getUpdateTime));
    }

    @Override
    public PageTemplate getPageById(Long id) {
        return this.getById(id);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public PageTemplate savePage(PageTemplate pageTemplate) {
        if (pageTemplate.getId() != null) {
            this.updateById(pageTemplate);
        } else {
            pageTemplate.setStatus(0); // 默认草稿
            this.save(pageTemplate);
        }
        // INFRA-014: Redis 缓存更新移到事务提交后执行，避免事务回滚导致缓存与 DB 不一致
        if (pageTemplate.getStatus() != null && pageTemplate.getStatus() == 1 && pageTemplate.getPageKey() != null) {
            final PageTemplate saved = pageTemplate;
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    updateRedisCache(saved);
                }
            });
        }
        return pageTemplate;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteById(Long id) {
        PageTemplate page = this.getById(id);
        // INFRA-014: 先删 DB，再在事务提交后删缓存，避免回滚导致缓存丢失
        this.removeById(id);
        if (page != null && page.getPageKey() != null && page.getStatus() != null && page.getStatus() == 1) {
            final String pageKey = page.getPageKey();
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    // BUG-P2-39修复: 删除版本缓存和版本指针
                    String currentVersionKey = getCurrentVersionKey(pageKey);
                    String currentVersion = stringRedisTemplate.opsForValue().get(currentVersionKey);
                    if (currentVersion != null) {
                        stringRedisTemplate.delete(getCacheKeyPrefix(pageKey) + currentVersion);
                    }
                    stringRedisTemplate.delete(currentVersionKey);
                }
            });
        }
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void publish(Long id) {
        PageTemplate page = this.getById(id);
        if (page == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "页面不存在");
        }
        page.setStatus(1);
        this.updateById(page);
        // INFRA-014: Redis 缓存更新移到事务提交后执行
        final PageTemplate published = page;
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                updateRedisCache(published);
            }
        });
    }

    @Override
    public PageTemplate getPublishedByKey(String pageKey) {
        // BUG-P2-39修复: 从版本号指针获取当前版本，再读对应版本缓存
        String currentVersionKey = getCurrentVersionKey(pageKey);
        String currentVersion = stringRedisTemplate.opsForValue().get(currentVersionKey);
        if (currentVersion != null) {
            String versionedKey = getCacheKeyPrefix(pageKey) + currentVersion;
            String cached = stringRedisTemplate.opsForValue().get(versionedKey);
            if (cached != null) {
                try {
                    PageTemplate page = objectMapper.readValue(cached, PageTemplate.class);
                    if (page != null) {
                        return page;
                    }
                } catch (Exception e) {
                    log.warn("页面模板缓存反序列化失败: pageKey={}, error={}", pageKey, e.getMessage());
                }
            }
        }
        // Redis没有，从数据库读
        PageTemplate page = this.getOne(new LambdaQueryWrapper<PageTemplate>()
                .eq(PageTemplate::getPageKey, pageKey)
                .eq(PageTemplate::getStatus, 1), false);
        if (page != null) {
            updateRedisCache(page);
        }
        return page;
    }

    /**
     * BUG-P2-39修复: 获取带版本号的缓存key
     * 格式: page:template:{pageKey}:v{updateTime.getTime()}
     */
    private String getVersionedCacheKey(PageTemplate page) {
        long version = page.getUpdateTime() != null ? page.getUpdateTime().toEpochSecond(java.time.ZoneOffset.UTC) : 0;
        return REDIS_KEY_PREFIX + page.getPageKey() + ":v" + version;
    }

    /**
     * BUG-P2-39修复: 获取当前版本指针key
     * 格式: page:template:{pageKey}:current_version
     */
    private String getCurrentVersionKey(String pageKey) {
        return REDIS_KEY_PREFIX + pageKey + ":current_version";
    }

    /**
     * BUG-P2-39修复: 获取无版本的基础key（用于删除旧版本）
     * 格式: page:template:{pageKey}:v*
     */
    private String getCacheKeyPrefix(String pageKey) {
        return REDIS_KEY_PREFIX + pageKey + ":v";
    }

    /**
     * INFRA-038: 将完整 PageTemplate 对象序列化为 JSON 存入 Redis，
     * 而非仅存储 schema 字符串，确保从缓存读取时所有字段完整。
     * BUG-P2-39修复: 缓存key追加版本号，更新时删除旧版本key
     */
    private void updateRedisCache(PageTemplate page) {
        if (page.getPageKey() != null && page.getSchema() != null) {
            try {
                String json = objectMapper.writeValueAsString(page);
                String versionedKey = getVersionedCacheKey(page);
                String currentVersionKey = getCurrentVersionKey(page.getPageKey());
                
                // 删除旧版本缓存key
                String oldVersion = stringRedisTemplate.opsForValue().get(currentVersionKey);
                if (oldVersion != null) {
                    String oldKey = getCacheKeyPrefix(page.getPageKey()) + oldVersion;
                    if (!oldKey.equals(versionedKey)) {
                        stringRedisTemplate.delete(oldKey);
                    }
                }
                
                // 写入新版本缓存
                stringRedisTemplate.opsForValue().set(versionedKey, json, 7, TimeUnit.DAYS);
                // 更新当前版本指针
                String versionStr = page.getUpdateTime() != null
                        ? String.valueOf(page.getUpdateTime().toEpochSecond(java.time.ZoneOffset.UTC)) : "0";
                stringRedisTemplate.opsForValue().set(currentVersionKey, versionStr, 8, TimeUnit.DAYS);
            } catch (Exception e) {
                log.warn("页面模板缓存更新失败: pageKey={}, error={}", page.getPageKey(), e.getMessage());
            }
        }
    }
}
