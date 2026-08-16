package com.feige.service.domain.operation.service;

import com.baomidou.mybatisplus.extension.service.IService;
import com.feige.service.domain.operation.entity.PageTemplate;

import java.util.List;

public interface PageTemplateService extends IService<PageTemplate> {

    /**
     * 获取所有页面列表
     */
    List<PageTemplate> listAll();

    /**
     * 获取页面详情 (修复: 原方法名与IService.getById冲突导致无限递归)
     */
    PageTemplate getPageById(Long id);

    /**
     * 保存页面（新建或更新）
     */
    PageTemplate savePage(PageTemplate pageTemplate);

    /**
     * 删除页面
     */
    void deleteById(Long id);

    /**
     * 发布页面
     */
    void publish(Long id);

    /**
     * 根据pageKey获取已发布的页面
     */
    PageTemplate getPublishedByKey(String pageKey);
}
