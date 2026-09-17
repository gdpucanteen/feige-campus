package com.feige.web.controller;

import com.feige.common.result.CommonResult;
import com.feige.common.result.PageResult;
import com.feige.common.security.SecurityUtils;
import com.feige.service.domain.operation.entity.Feedback;
import com.feige.service.domain.operation.service.FeedbackService;
import com.feige.web.security.RateLimit;
import com.feige.web.util.RequestAttributes;
import jakarta.servlet.http.HttpServletRequest;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/v1/feedback")
@RequiredArgsConstructor
public class FeedbackController {
    private final FeedbackService feedbackService;

    @GetMapping("/list")
    public CommonResult<PageResult<Feedback>> listMine(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int pageSize,
            HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        return CommonResult.ok(PageResult.from(feedbackService.listMine(userId, page, pageSize)));
    }

    @PostMapping("/submit")
    @RateLimit(key = "user", limit = 5, window = 300, name = "feedback-submit")
    public CommonResult<Feedback> submit(@RequestBody SubmitDTO dto, HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        Integer schoolId = RequestAttributes.schoolIdInt(request.getAttribute("schoolId"));
        return CommonResult.ok(feedbackService.submit(userId, schoolId, dto.type, dto.content, dto.contact));
    }

    @GetMapping("/admin/list")
    @PreAuthorize("hasRole('ADMIN')")
    public CommonResult<PageResult<Feedback>> adminList(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int pageSize,
            @RequestParam(required = false) String status,
            HttpServletRequest request) {
        Integer schoolId = adminSchoolScope(request);
        return CommonResult.ok(PageResult.from(feedbackService.listAdmin(schoolId, status, page, pageSize)));
    }

    @PutMapping("/admin/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    public CommonResult<Void> reply(@PathVariable String id, @RequestBody ReplyDTO dto,
                                    HttpServletRequest request) {
        Integer schoolId = adminSchoolScope(request);
        String operator = (String) request.getAttribute("userId");
        feedbackService.reply(id, schoolId, dto.status, dto.reply, operator);
        return CommonResult.ok();
    }

    /** Platform administrators use a null scope to query/update across schools. */
    private Integer adminSchoolScope(HttpServletRequest request) {
        if (SecurityUtils.isSuperAdmin()) return null;
        return RequestAttributes.schoolIdInt(request.getAttribute("schoolId"));
    }

    @Data
    public static class SubmitDTO { private String type; private String content; private String contact; }
    @Data
    public static class ReplyDTO { private String status; private String reply; }
}
