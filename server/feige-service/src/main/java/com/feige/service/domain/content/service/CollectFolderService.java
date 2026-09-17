package com.feige.service.domain.content.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.service.domain.content.entity.CollectFolder;
import com.feige.service.domain.content.entity.CollectFolderItem;
import com.feige.service.domain.content.entity.Content;
import com.feige.service.domain.content.mapper.CollectFolderItemMapper;
import com.feige.service.domain.content.mapper.CollectFolderMapper;
import com.feige.common.utils.IdUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * P1-8: 收藏夹服务 — 多文件夹收藏
 * 归属校验：所有操作均校验 folder.userId == 当前用户，防越权。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CollectFolderService extends ServiceImpl<CollectFolderMapper, CollectFolder> {

    private final CollectFolderItemMapper folderItemMapper;
    private final ContentService contentService;

    /** 文件夹数量上限，防滥用 */
    private static final int MAX_FOLDERS = 50;
    /** 单文件夹内容上限 */
    private static final int MAX_ITEMS_PER_FOLDER = 500;

    /** 用户的文件夹列表（含每个文件夹的内容数） */
    public List<Map<String, Object>> listFolders(String userId) {
        List<CollectFolder> folders = list(new LambdaQueryWrapper<CollectFolder>()
                .eq(CollectFolder::getUserId, userId)
                .orderByDesc(CollectFolder::getCreateTime));
        List<Map<String, Object>> result = new ArrayList<>(folders.size());
        for (CollectFolder folder : folders) {
            Long count = folderItemMapper.selectCount(new LambdaQueryWrapper<CollectFolderItem>()
                    .eq(CollectFolderItem::getFolderId, folder.getId()));
            Map<String, Object> row = new HashMap<>();
            row.put("id", folder.getId());
            row.put("name", folder.getName());
            row.put("count", count);
            row.put("createTime", folder.getCreateTime());
            result.add(row);
        }
        return result;
    }

    public CollectFolder create(String userId, String name) {
        if (name == null || name.trim().isEmpty()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "文件夹名称不能为空");
        }
        String trimmed = name.trim();
        if (trimmed.length() > 50) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "文件夹名称过长");
        }
        Long existing = count(new LambdaQueryWrapper<CollectFolder>()
                .eq(CollectFolder::getUserId, userId)
                .eq(CollectFolder::getName, trimmed));
        if (existing > 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "同名文件夹已存在");
        }
        Long total = count(new LambdaQueryWrapper<CollectFolder>().eq(CollectFolder::getUserId, userId));
        if (total >= MAX_FOLDERS) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "收藏夹数量已达上限");
        }
        CollectFolder folder = new CollectFolder()
                .setUserId(userId)
                .setName(trimmed);
        folder.setCreateTime(LocalDateTime.now());
        folder.setUpdateTime(LocalDateTime.now());
        save(folder);
        return folder;
    }

    public void rename(String userId, String folderId, String name) {
        CollectFolder folder = requireOwned(userId, folderId);
        if (name == null || name.trim().isEmpty()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "文件夹名称不能为空");
        }
        folder.setName(name.trim());
        folder.setUpdateTime(LocalDateTime.now());
        updateById(folder);
    }

    @Transactional(rollbackFor = Exception.class)
    public void delete(String userId, String folderId) {
        requireOwned(userId, folderId);
        removeById(folderId);
        folderItemMapper.delete(new LambdaQueryWrapper<CollectFolderItem>()
                .eq(CollectFolderItem::getFolderId, folderId));
    }

    /** 将帖子加入文件夹（同一文件夹同一帖子去重） */
    public void addItem(String userId, String folderId, String contentId) {
        CollectFolder folder = requireOwned(userId, folderId);
        if (contentService.getById(contentId) == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "帖子不存在");
        }
        Long existing = folderItemMapper.selectCount(new LambdaQueryWrapper<CollectFolderItem>()
                .eq(CollectFolderItem::getFolderId, folderId)
                .eq(CollectFolderItem::getContentId, contentId));
        if (existing > 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "已在文件夹中");
        }
        Long count = folderItemMapper.selectCount(new LambdaQueryWrapper<CollectFolderItem>()
                .eq(CollectFolderItem::getFolderId, folderId));
        if (count >= MAX_ITEMS_PER_FOLDER) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "文件夹内容已达上限");
        }
        CollectFolderItem item = new CollectFolderItem()
                .setFolderId(folder.getId())
                .setUserId(userId)
                .setContentId(contentId);
        item.setCreateTime(LocalDateTime.now());
        folderItemMapper.insert(item);
    }

    public void removeItem(String userId, String folderId, String contentId) {
        requireOwned(userId, folderId);
        folderItemMapper.delete(new LambdaQueryWrapper<CollectFolderItem>()
                .eq(CollectFolderItem::getFolderId, folderId)
                .eq(CollectFolderItem::getContentId, contentId));
    }

    /** 文件夹内的帖子列表 */
    public Page<Content> folderContents(String userId, String folderId, int page, int pageSize) {
        requireOwned(userId, folderId);
        List<CollectFolderItem> items = folderItemMapper.selectList(new LambdaQueryWrapper<CollectFolderItem>()
                .eq(CollectFolderItem::getFolderId, folderId)
                .orderByDesc(CollectFolderItem::getCreateTime));
        Page<Content> result = new Page<>(page, pageSize, items.size());
        if (items.isEmpty()) {
            result.setRecords(List.of());
            return result;
        }
        int from = (page - 1) * pageSize;
        if (from >= items.size()) {
            result.setRecords(List.of());
            return result;
        }
        List<String> ids = items.subList(from, Math.min(from + pageSize, items.size()))
                .stream().map(CollectFolderItem::getContentId).toList();
        Map<String, Content> contentMap = new HashMap<>();
        for (Content c : contentService.listByIds(ids)) {
            contentMap.put(c.getContentId(), c);
        }
        // 按加入时间顺序回填，过滤已删除内容
        result.setRecords(ids.stream()
                .map(contentMap::get)
                .filter(java.util.Objects::nonNull)
                .toList());
        return result;
    }

    /** 归属校验 — 非本人文件夹直接 404 */
    private CollectFolder requireOwned(String userId, String folderId) {
        CollectFolder folder = getById(folderId);
        if (folder == null || !folder.getUserId().equals(userId)) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "文件夹不存在");
        }
        return folder;
    }
}
