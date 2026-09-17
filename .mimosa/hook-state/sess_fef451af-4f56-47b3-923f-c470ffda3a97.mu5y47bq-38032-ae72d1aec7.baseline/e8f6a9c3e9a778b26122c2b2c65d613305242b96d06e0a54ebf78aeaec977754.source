package com.feige.web.controller.internal;

import com.feige.common.api.client.ContentInternalClient;
import com.feige.common.api.dto.ContentDTO;
import com.feige.service.domain.content.entity.Content;
import com.feige.service.domain.content.service.ContentService;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

/**
 * Content 服务内部 API — 供同应用内其他模块调用
 */
@Slf4j
@RestController
@RequestMapping("/api/internal")
@RequiredArgsConstructor
public class ContentInternalController implements ContentInternalClient {

    private final ContentService contentService;

    @Override
    @GetMapping("/contents/{contentId}")
    public ContentDTO getContentById(@PathVariable("contentId") String contentId) {
        Content content = contentService.getById(contentId);
        if (content == null) return null;
        ContentDTO dto = new ContentDTO();
        dto.setId(content.getContentId());
        dto.setTitle(content.getTitle());
        dto.setUserId(content.getUserId());
        dto.setStatus(content.getContentState());
        dto.setPlateId(content.getPlateId());
        dto.setSchoolId(content.getSchoolId());
        dto.setViewCount(content.getReadNum());
        dto.setLikeCount(content.getUpNum());
        dto.setCommentCount(content.getCommentNum());
        dto.setCreatedAt(content.getCreateTime());
        return dto;
    }

    @Override
    @PutMapping("/contents/{contentId}/status")
    public Boolean updateContentStatus(
            @PathVariable("contentId") String contentId,
            @RequestParam("status") Integer status,
            @RequestParam(value = "reason", required = false) String reason) {
        contentService.updateContentState(contentId, status);
        return Boolean.TRUE;
    }

    @Override
    @PutMapping("/contents/{contentId}/view")
    public Boolean incrementViewCount(@PathVariable("contentId") String contentId) {
        // 使用原子更新避免竞态条件 (read-then-write → atomic SQL increment)
        boolean affected = contentService.update(null,
                new LambdaUpdateWrapper<Content>()
                        .eq(Content::getContentId, contentId)
                        .setSql("readNum = readNum + 1")
                        .setSql("realReadNum = realReadNum + 1"));
        return affected;
    }
}
