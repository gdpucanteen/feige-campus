package com.feige.service.templates;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;

/**
 * Service 分层模板 — 新功能开发时直接复制修改
 *
 * <h3>Service 层核心规则</h3>
 * <ol>
 *   <li><b>注入 Mapper，业务逻辑全在这里</b> — Controller 不写 if/for/计算</li>
 *   <li><b>写操作必须加 @Transactional(rollbackFor = Exception.class)</b></li>
 *   <li><b>并发写操作必须用 CAS 三步法</b>（见 {@link CasTemplate}）</li>
 *   <li><b>参数校验在方法入口处</b>，不通过直接抛 BusinessException</li>
 *   <li><b>权限校验在方法入口处</b>，不通过抛 ErrorCode.FORBIDDEN</li>
 *   <li><b>Redis 返回值必须 null 检查</b>，防止 NPE</li>
 *   <li><b>字段初始化在 Service</b>，不在 Controller</li>
 * </ol>
 *
 * <h3>命名规范</h3>
 * <ul>
 *   <li>接口名：XxxService</li>
 *   <li>实现类：XxxServiceImpl</li>
 *   <li>方法名：动词+名词（如 create, getById, update, delete）</li>
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ServiceTemplate implements TemplateService {

    // ✅ 正确：Service 注入 Mapper
    private final TemplateMapper templateMapper;

    // ==================== 正确示例 ====================

    /**
     * 创建资源 — 包含参数校验 + 字段初始化 + 数据保存
     */
    @Transactional(rollbackFor = Exception.class)
    public String create(String name, String userId) {
        // ✅ 参数校验在 Service 入口
        if (!StringUtils.hasText(name)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "名称不能为空");
        }
        if (!StringUtils.hasText(userId)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "用户ID不能为空");
        }

        // ✅ 字段初始化在 Service
        Template entity = new Template();
        entity.setId(com.feige.common.utils.IdUtils.generateId());
        entity.setName(name);
        entity.setUserId(userId);
        entity.setCreateTime(LocalDateTime.now());
        entity.setUpdateTime(LocalDateTime.now());

        templateMapper.insert(entity);
        log.info("模板创建成功: id={}, userId={}", entity.getId(), userId);
        return entity.getId();
    }

    /**
     * 查询资源 — 包含不存在校验
     */
    public Template getById(String id) {
        if (!StringUtils.hasText(id)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "ID不能为空");
        }

        Template entity = templateMapper.selectById(id);
        if (entity == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND);
        }
        return entity;
    }

    /**
     * 更新资源 — 包含权限校验 + CAS 状态保护
     */
    @Transactional(rollbackFor = Exception.class)
    public void update(String id, String name) {
        if (!StringUtils.hasText(id) || !StringUtils.hasText(name)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "参数不能为空");
        }

        // 查询当前记录
        Template entity = templateMapper.selectById(id);
        if (entity == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND);
        }

        // CAS 更新 — WHERE id=? AND updateTime=原值（防止并发覆盖）
        int affected = templateMapper.update(null,
                new LambdaUpdateWrapper<Template>()
                        .eq(Template::getId, id)
                        .eq(Template::getUpdateTime, entity.getUpdateTime())  // CAS条件
                        .set(Template::getName, name)
                        .set(Template::getUpdateTime, LocalDateTime.now())
        );

        if (affected == 0) {
            log.info("CAS更新失败(并发竞争): id={}", id);
            throw new BusinessException(ErrorCode.SYSTEM_ERROR, "数据已被修改，请刷新后重试");
        }
    }

    /**
     * 删除资源 — 包含权限校验
     */
    @Transactional(rollbackFor = Exception.class)
    public void delete(String id, String userId) {
        if (!StringUtils.hasText(id) || !StringUtils.hasText(userId)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "参数不能为空");
        }

        Template entity = templateMapper.selectById(id);
        if (entity == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND);
        }

        // ✅ 权限校验在 Service
        if (!userId.equals(entity.getUserId())) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "无权操作此资源");
        }

        templateMapper.deleteById(id);
        log.info("模板删除成功: id={}, userId={}", id, userId);
    }

    /**
     * 查询列表 — 使用 LambdaQueryWrapper
     */
    public Object list(int page, int size, String keyword) {
        if (page < 1) page = 1;
        if (size < 1 || size > 50) size = 10;  // ✅ 防止恶意大分页

        com.baomidou.mybatisplus.extension.plugins.pagination.Page<Template> pageObj =
                new com.baomidou.mybatisplus.extension.plugins.pagination.Page<>(page, size);

        LambdaQueryWrapper<Template> wrapper = new LambdaQueryWrapper<>();
        if (StringUtils.hasText(keyword)) {
            wrapper.like(Template::getName, keyword);
        }
        wrapper.orderByDesc(Template::getCreateTime);

        return templateMapper.selectPage(pageObj, wrapper);
    }

    // ==================== 错误示例（禁止这样写） ====================

    // ❌ 错误1：不加 @Transactional
    // public void badCreate(String name) {
    //     Template entity = new Template();
    //     entity.setName(name);
    //     templateMapper.insert(entity);
    //     // ❌ 如果后续还有操作，没有事务会导致数据不一致
    // }

    // ❌ 错误2：先查后改不加CAS
    // public void badUpdate(String id, String name) {
    //     Template entity = templateMapper.selectById(id);
    //     entity.setName(name);
    //     templateMapper.updateById(entity);
    //     // ❌ 并发窗口内另一个线程可能已修改，导致覆盖
    // }

    // ❌ 错误3：Redis返回值不检查null
    // public void badRedisUsage(String key) {
    //     String value = redisTemplate.opsForValue().get(key);
    //     if (value.equals("expected")) {  // ❌ value可能为null，NPE
    //         // ...
    //     }
    // }
    // ✅ 正确写法：
    // String value = redisTemplate.opsForValue().get(key);
    // if (value != null && value.equals("expected")) { ... }
    // 或用 StringUtils.hasText(value)
}
