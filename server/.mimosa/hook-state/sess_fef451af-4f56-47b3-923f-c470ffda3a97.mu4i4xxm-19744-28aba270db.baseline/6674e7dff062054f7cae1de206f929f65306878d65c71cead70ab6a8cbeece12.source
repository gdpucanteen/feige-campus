package com.feige.service.domain.content.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.service.domain.content.entity.Content;
import com.feige.service.domain.content.entity.HotPostLibrary;
import com.feige.service.domain.content.entity.HotPostUser;
import com.feige.service.domain.content.mapper.HotPostLibraryMapper;
import com.feige.service.domain.content.mapper.HotPostUserMapper;
import com.feige.service.domain.content.service.ContentService;
import com.feige.service.domain.content.service.HotPostService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.Collectors;

/**
 * 热帖推荐服务实现
 * 重构: 将 ContentController 中的热帖推荐逻辑全部下沉至此
 *
 * 核心流程:
 * 1. 查询该学校的热帖库
 * 2. 查询用户已推送过的热帖(去重)
 * 3. 过滤已推送过的，随机选一个
 * 4. 全部推送完则重置用户记录
 * 5. 记录已推送
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class HotPostServiceImpl implements HotPostService {

    private final HotPostLibraryMapper hotPostLibraryMapper;
    private final HotPostUserMapper hotPostUserMapper;
    private final ContentService contentService;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Content getHotPost(int schoolId, String userId) {
        if (userId == null) {
            return null;
        }

        // Bug #154: 查询热帖库时过滤已删除/已下架的帖子
        List<HotPostLibrary> allLibrary = hotPostLibraryMapper.selectList(
                new LambdaQueryWrapper<HotPostLibrary>()
                        .eq(HotPostLibrary::getSchoolId, schoolId)
                        .eq(HotPostLibrary::getIsActive, 1));
        // BUG-15 修复: 改用无副作用的 getById 读取。
        // 原实现调 getContentById，其内部每次调用无条件 INCR feige:content:views: 并每10次回写 DB，
        // 导致每次热帖推荐请求把全校热帖阅读量各刷 +1，readNum 统计被系统性污染。
        List<HotPostLibrary> library = new java.util.ArrayList<>();
        for (HotPostLibrary h : allLibrary) {
            Content content = contentService.getById(h.getContentId());
            // getById 查不到（已删除/逻辑删除）或非正常状态（下架/折叠/待审）→ 跳过
            if (content == null || content.getContentState() != 0) {
                log.debug("热帖库中帖子已删除或状态不可用: contentId={}", h.getContentId());
                continue;
            }
            // P0-4: 仅自己可见的帖子不进入公共推荐流
            if (content.getVisibleRange() != 0) {
                log.debug("热帖库中帖子为仅自己可见，跳过: contentId={}", h.getContentId());
                continue;
            }
            library.add(h);
        }
        if (library.isEmpty()) {
            return null;
        }

        // 2. 查询用户已推送过的热帖
        List<HotPostUser> pushed = hotPostUserMapper.selectList(
                new LambdaQueryWrapper<HotPostUser>()
                        .eq(HotPostUser::getUserId, userId)
                        .select(HotPostUser::getContentId));
        Set<String> pushedIds = pushed.stream()
                .map(HotPostUser::getContentId)
                .collect(Collectors.toSet());

        // 3. 过滤已推送过的，随机选一个
        List<HotPostLibrary> candidates = library.stream()
                .filter(h -> !pushedIds.contains(h.getContentId()))
                .toList();
        if (candidates.isEmpty()) {
            // 全部推送完了，重置用户记录
            hotPostUserMapper.delete(
                    new LambdaQueryWrapper<HotPostUser>()
                            .eq(HotPostUser::getUserId, userId));
            candidates = library;
        }

        // 随机选一个 — 使用ThreadLocalRandom避免多线程CAS竞争
        HotPostLibrary selected = candidates.get(
                ThreadLocalRandom.current().nextInt(candidates.size()));

        // 4. 记录已推送
        HotPostUser record = new HotPostUser();
        record.setUserId(userId);
        record.setContentId(selected.getContentId());
        record.setPushTime(LocalDateTime.now());
        record.setCreateTime(LocalDateTime.now());
        try {
            hotPostUserMapper.insert(record);
        } catch (org.springframework.dao.DuplicateKeyException e) {
            // BUG-15 修复: 并发请求重复推送同一帖 — 依赖 (userId,contentId) 唯一约束幂等
            //（约束迁移若未就绪则不会触发本分支，check-then-act 窗口仍在，待 DDL 兜底）
            log.info("热帖推送记录已存在，幂等跳过: userId={}, contentId={}", userId, selected.getContentId());
        }

        // 5. 返回帖子内容 — 无副作用读取，推荐列表不属于详情浏览，不刷阅读量（BUG-15）
        return contentService.getById(selected.getContentId());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void addHotPost(String contentId, int schoolId, int weight) {
        // Bug #155: addHotPost完整参数校验
        if (contentId == null || contentId.trim().isEmpty()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "帖子ID不能为空");
        }
        if (schoolId <= 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "学校ID无效");
        }
        if (weight < 0 || weight > 1000) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "权重值应在0-1000之间");
        }

        // Bug #155: 校验帖子存在且未删除 — BUG-15: 改用无副作用的 getById
        Content content = contentService.getById(contentId);
        if (content == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "帖子不存在");
        }
        if (content.getContentState() != 0) {
            throw new BusinessException(ErrorCode.CONTENT_ALREADY_DELETED, "帖子已删除，不可添加为热帖");
        }

        // 去重检查
        Long existing = hotPostLibraryMapper.selectCount(
                new LambdaQueryWrapper<HotPostLibrary>()
                        .eq(HotPostLibrary::getContentId, contentId)
                        .eq(HotPostLibrary::getSchoolId, schoolId));
        if (existing > 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "该帖子已在热帖库中");
        }

        HotPostLibrary entry = new HotPostLibrary();
        entry.setContentId(contentId);
        entry.setSchoolId(schoolId);
        entry.setWeight(weight);
        entry.setIsActive(1);
        entry.setCreateTime(LocalDateTime.now());
        hotPostLibraryMapper.insert(entry);
        log.info("添加热帖: contentId={}, schoolId={}", contentId, schoolId);
    }

    @Override
    public List<HotPostLibrary> getHotPostLibrary(int schoolId) {
        return hotPostLibraryMapper.selectList(
                new LambdaQueryWrapper<HotPostLibrary>()
                        .eq(HotPostLibrary::getSchoolId, schoolId)
                        .eq(HotPostLibrary::getIsActive, 1));
    }

    @Override
    public List<java.util.Map<String, Object>> getHotPostLibraryDetail(int schoolId) {
        List<HotPostLibrary> entries = getHotPostLibrary(schoolId);
        if (entries.isEmpty()) {
            return List.of();
        }
        // 批量取帖子展示信息
        List<String> contentIds = entries.stream().map(HotPostLibrary::getContentId).toList();
        java.util.Map<String, Content> contentMap = contentService.listByIds(contentIds).stream()
                .collect(Collectors.toMap(Content::getContentId, c -> c, (a, b) -> a));
        List<java.util.Map<String, Object>> result = new java.util.ArrayList<>(entries.size());
        for (HotPostLibrary entry : entries) {
            java.util.Map<String, Object> row = new java.util.HashMap<>();
            row.put("id", entry.getId());
            row.put("contentId", entry.getContentId());
            row.put("weight", entry.getWeight());
            row.put("createTime", entry.getCreateTime());
            Content c = contentMap.get(entry.getContentId());
            if (c != null) {
                row.put("title", c.getTitle());
                row.put("nickName", c.getUserId());
                row.put("upNum", c.getUpNum());
                row.put("contentState", c.getContentState());
            }
            result.add(row);
        }
        return result;
    }

    @Override
    public void setHotPostActive(String id, boolean active) {
        HotPostLibrary entry = hotPostLibraryMapper.selectById(id);
        if (entry == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "热帖记录不存在");
        }
        entry.setIsActive(active ? 1 : 0);
        hotPostLibraryMapper.updateById(entry);
        log.info("热帖上下架: id={}, active={}", id, active);
    }
}
