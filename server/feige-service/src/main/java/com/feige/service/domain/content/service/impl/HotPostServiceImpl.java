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

        // 1. 查询该学校的热帖库
        List<HotPostLibrary> library = hotPostLibraryMapper.selectList(
                new LambdaQueryWrapper<HotPostLibrary>()
                        .eq(HotPostLibrary::getSchoolId, schoolId)
                        .eq(HotPostLibrary::getIsActive, 1));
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
        hotPostUserMapper.insert(record);

        // 5. 返回帖子内容
        return contentService.getContentById(selected.getContentId());
    }

    @Override
    public void addHotPost(String contentId, int schoolId, int weight) {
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
}
