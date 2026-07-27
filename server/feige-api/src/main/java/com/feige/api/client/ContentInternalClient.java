package com.feige.api.client;

import com.feige.api.dto.ContentDTO;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestParam;

/**
 * Content 服务 Feign 客户端 — 供其他微服务调用
 */
@FeignClient(name = "feige-content-service", path = "/api/internal")
public interface ContentInternalClient {

    /**
     * 根据 ID 获取内容
     */
    @GetMapping("/contents/{contentId}")
    ContentDTO getContentById(@PathVariable("contentId") String contentId);

    /**
     * 更新内容状态 (审核/发布/拒绝)
     */
    @PutMapping("/contents/{contentId}/status")
    Boolean updateContentStatus(
        @PathVariable("contentId") String contentId,
        @RequestParam("status") Integer status,
        @RequestParam(value = "reason", required = false) String reason
    );

    /**
     * 增加浏览量
     */
    @PutMapping("/contents/{contentId}/view")
    Boolean incrementViewCount(@PathVariable("contentId") String contentId);
}
