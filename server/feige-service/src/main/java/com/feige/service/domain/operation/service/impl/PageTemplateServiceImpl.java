package com.feige.service.domain.operation.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.service.domain.operation.entity.PageTemplate;
import com.feige.service.domain.operation.mapper.PageTemplateMapper;
import com.feige.service.domain.operation.service.PageTemplateService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.concurrent.TimeUnit;

@Service
@RequiredArgsConstructor
@Slf4j
public class PageTemplateServiceImpl extends ServiceImpl<PageTemplateMapper, PageTemplate> implements PageTemplateService {

    private final StringRedisTemplate stringRedisTemplate;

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
        // 如果已发布，更新Redis缓存
        if (pageTemplate.getStatus() != null && pageTemplate.getStatus() == 1 && pageTemplate.getPageKey() != null) {
            updateRedisCache(pageTemplate);
        }
        return pageTemplate;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteById(Long id) {
        PageTemplate page = this.getById(id);
        if (page != null && page.getPageKey() != null && page.getStatus() != null && page.getStatus() == 1) {
            stringRedisTemplate.delete(REDIS_KEY_PREFIX + page.getPageKey());
        }
        this.removeById(id);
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
        // 更新Redis缓存，小程序即时生效
        updateRedisCache(page);
    }

    @Override
    public PageTemplate getPublishedByKey(String pageKey) {
        // 先从Redis读取
        String cached = stringRedisTemplate.opsForValue().get(REDIS_KEY_PREFIX + pageKey);
        if (cached != null) {
            PageTemplate page = new PageTemplate();
            page.setPageKey(pageKey);
            page.setSchema(cached);
            page.setStatus(1);
            return page;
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

    private void updateRedisCache(PageTemplate page) {
        if (page.getPageKey() != null && page.getSchema() != null) {
            stringRedisTemplate.opsForValue().set(
                    REDIS_KEY_PREFIX + page.getPageKey(),
                    page.getSchema(),
                    7,
                    TimeUnit.DAYS
            );
        }
    }
}
