package com.feige.service.domain.operation.service;

import com.baomidou.mybatisplus.extension.service.IService;
import com.feige.common.result.PageResult;
import com.feige.service.domain.operation.entity.PageTemplate;
import com.feige.service.domain.operation.entity.PageTemplateRevision;

import java.util.List;

public interface PageTemplateService extends IService<PageTemplate> {

    /**
     * 获取所有页面列表
     */
    List<PageTemplate> listAll(Integer schoolId);

    /**
     * 获取页面详情 (修复: 原方法名与IService.getById冲突导致无限递归)
     */
    PageTemplate getPageById(Long id, Integer schoolId);

    /**
     * 保存页面（新建或更新）
     */
    PageTemplate savePage(PageTemplate pageTemplate);

    /**
     * 删除页面
     */
    void deleteById(Long id, Integer schoolId);

    /**
     * 发布页面
     */
    void publish(Long id, Integer schoolId);

    /**
     * 根据pageKey获取已发布的页面
     */
    PageTemplate getPublishedByKey(String pageKey, Integer schoolId);

    PageTemplateDraftResult saveDraft(PageTemplateDraftCommand command);

    PageTemplateReleaseResult publish(PageTemplatePublishCommand command);

    PageResult<PageTemplateRevision> listVersions(long templateId, int page, int pageSize, Integer schoolId);

    PageTemplateRevision getVersion(long templateId, long revisionId, Integer schoolId);

    PageTemplateDraftResult rollback(PageTemplateRollbackCommand command);
}
