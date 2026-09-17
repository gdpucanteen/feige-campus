package com.feige.service.domain.operation.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.common.result.PageResult;
import com.feige.service.domain.operation.entity.PageBuilderTemplate;
import com.feige.service.domain.operation.mapper.PageBuilderTemplateMapper;
import com.feige.service.domain.operation.service.PageBuilderTemplateSaveCommand;
import com.feige.service.domain.operation.service.PageTemplateLibraryService;
import com.feige.service.domain.operation.service.PageTemplateService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 云端模板库实现（pm-editor P1-6）。
 *
 * schema 校验复用 {@link PageTemplateService#validateSchema(String)}（即 PageTemplateServiceImpl.canonicalSchema，
 * 项目内与前端 parsePageSchema 等价的 Java 校验：legacy 归一 / schemaVersion=1 / ≤100 块 / 块类型白名单 /
 * id 唯一 / 深度≤8 / URL 安全 / 500KB 上限），保证模板与页面保存走同一校验入口。
 */
@Service
@Slf4j
public class PageTemplateLibraryServiceImpl extends ServiceImpl<PageBuilderTemplateMapper, PageBuilderTemplate>
        implements PageTemplateLibraryService {

    private static final int MAX_NAME_LENGTH = 60;
    private static final int MAX_DESCRIPTION_LENGTH = 255;
    private static final int MAX_THUMB_URL_LENGTH = 500;

    private final PageTemplateService pageTemplateService;

    @Autowired
    public PageTemplateLibraryServiceImpl(PageTemplateService pageTemplateService) {
        this.pageTemplateService = pageTemplateService;
    }

    @Override
    public PageResult<PageBuilderTemplate> listTemplates(Integer schoolId, String creatorId, String keyword, int page, int pageSize) {
        int safePage = Math.max(1, page);
        int safePageSize = Math.min(100, Math.max(1, pageSize));
        LambdaQueryWrapper<PageBuilderTemplate> wrapper = new LambdaQueryWrapper<>();
        addVisibilityScope(wrapper, schoolId, creatorId);
        if (keyword != null && !keyword.isBlank()) {
            String kw = keyword.trim();
            wrapper.and(w -> w.like(PageBuilderTemplate::getName, kw).or().like(PageBuilderTemplate::getDescription, kw));
        }
        Page<PageBuilderTemplate> result = this.page(new Page<>(safePage, safePageSize),
                wrapper.orderByDesc(PageBuilderTemplate::getIsOfficial).orderByDesc(PageBuilderTemplate::getUpdateTime));
        return PageResult.from(result);
    }

    @Override
    public PageBuilderTemplate getTemplate(long id, Integer schoolId) {
        PageBuilderTemplate template = this.getById(id);
        if (template == null || !isVisible(template, schoolId)) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "模板不存在");
        }
        return template;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public PageBuilderTemplate saveTemplate(PageBuilderTemplateSaveCommand command) {
        String name = command.name() == null ? "" : command.name().trim();
        if (name.isEmpty()) throw new BusinessException(ErrorCode.VALIDATION_ERROR, "模板名称不能为空");
        if (name.length() > MAX_NAME_LENGTH) throw new BusinessException(ErrorCode.VALIDATION_ERROR, "模板名称不能超过60字");
        if (command.description() != null && command.description().length() > MAX_DESCRIPTION_LENGTH) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "模板描述不能超过255字");
        }
        if (command.thumbUrl() != null && command.thumbUrl().length() > MAX_THUMB_URL_LENGTH) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "缩略图地址过长");
        }
        // 与页面保存同一 schema 校验入口：非法/超限 schema 在入库前被拦截
        String canonical = pageTemplateService.validateSchema(command.schema());
        PageBuilderTemplate template = new PageBuilderTemplate()
                .setName(name)
                .setDescription(command.description() == null ? null : command.description().trim())
                .setSchema(canonical)
                .setThumbUrl(command.thumbUrl())
                .setCreatorId(command.creatorId() == null || command.creatorId().isBlank() ? "admin" : command.creatorId())
                .setSchoolId(command.schoolId() == null ? 0 : command.schoolId())
                .setIsOfficial(0);
        this.save(template);
        if (template.getId() == null) {
            throw new BusinessException(ErrorCode.SYSTEM_ERROR, "模板保存失败");
        }
        return template;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void deleteTemplate(long id, Integer schoolId, String actorId) {
        PageBuilderTemplate template = this.getById(id);
        if (template == null || !isVisible(template, schoolId)) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "模板不存在");
        }
        boolean platformAdmin = schoolId == null || schoolId <= 0;
        boolean isCreator = actorId != null && !actorId.isBlank() && actorId.equals(template.getCreatorId());
        if (!platformAdmin && !isCreator) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "仅模板创建者或平台管理员可删除");
        }
        this.removeById(id);
    }

    /** 平台级管理员不加过滤；学校管理员可见 官方 + 全局 + 本校 + 本人创建。 */
    private void addVisibilityScope(LambdaQueryWrapper<PageBuilderTemplate> wrapper, Integer schoolId, String creatorId) {
        if (schoolId == null || schoolId <= 0) return;
        wrapper.and(w -> {
            w.eq(PageBuilderTemplate::getSchoolId, schoolId)
                    .or().eq(PageBuilderTemplate::getSchoolId, 0)
                    .or().eq(PageBuilderTemplate::getIsOfficial, 1);
            if (creatorId != null && !creatorId.isBlank()) {
                w.or().eq(PageBuilderTemplate::getCreatorId, creatorId);
            }
        });
    }

    /** 与 PageTemplateServiceImpl.isSchoolVisible 同口径，官方模板跨校可见。 */
    private boolean isVisible(PageBuilderTemplate template, Integer schoolId) {
        if (schoolId == null || schoolId <= 0) return true;
        if (template.getIsOfficial() != null && template.getIsOfficial() == 1) return true;
        Integer templateSchoolId = template.getSchoolId();
        return templateSchoolId == null || templateSchoolId <= 0 || schoolId.equals(templateSchoolId);
    }
}
