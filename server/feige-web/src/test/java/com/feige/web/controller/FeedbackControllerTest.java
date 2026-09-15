package com.feige.web.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.result.CommonResult;
import com.feige.common.result.PageResult;
import com.feige.common.security.SecurityUtils;
import com.feige.service.domain.operation.entity.Feedback;
import com.feige.service.domain.operation.service.FeedbackService;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class FeedbackControllerTest {
    @Mock private FeedbackService feedbackService;
    @Mock private HttpServletRequest request;

    @Test
    void adminList_platformAdminUsesCrossSchoolScope() {
        FeedbackController controller = new FeedbackController(feedbackService);
        when(feedbackService.listAdmin(isNull(), eq("pending"), eq(1), eq(20)))
                .thenReturn(new Page<>(1, 20));

        try (MockedStatic<SecurityUtils> security = mockStatic(SecurityUtils.class)) {
            security.when(SecurityUtils::isSuperAdmin).thenReturn(true);
            CommonResult<PageResult<Feedback>> result = controller.adminList(1, 20, "pending", request);
            assertEquals(200, result.getCode());
        }

        verify(feedbackService).listAdmin(isNull(), eq("pending"), eq(1), eq(20));
    }
}
