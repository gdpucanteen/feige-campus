package com.feige.web.controller.internal;

import com.feige.common.api.dto.ContentDTO;
import com.feige.service.domain.content.entity.Content;
import com.feige.service.domain.content.service.ContentService;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.*;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("Content内部API控制器测试")
class ContentInternalControllerTest {

    @InjectMocks
    private ContentInternalController contentInternalController;

    @Mock
    private ContentService contentService;

    @Test
    @DisplayName("正常场景 - 根据contentId获取内容")
    void testGetContentById_success() {
        Content content = new Content();
        content.setContentId("content001");
        content.setTitle("测试帖子");
        content.setUserId("user001");
        content.setContentState(0);
        content.setPlateId("plate001");
        content.setSchoolId(1);
        content.setReadNum(100);
        content.setUpNum(50);
        content.setCommentNum(10);
        when(contentService.getById("content001")).thenReturn(content);

        ContentDTO dto = contentInternalController.getContentById("content001");

        assertNotNull(dto);
        assertEquals("content001", dto.getId());
        assertEquals("测试帖子", dto.getTitle());
        assertEquals("user001", dto.getUserId());
        assertEquals(0, dto.getStatus());
        assertEquals(100, dto.getViewCount());
        assertEquals(50, dto.getLikeCount());
        assertEquals(10, dto.getCommentCount());
    }

    @Test
    @DisplayName("边界条件 - 内容不存在返回null")
    void testGetContentById_notFound_returnsNull() {
        when(contentService.getById("content999")).thenReturn(null);

        ContentDTO dto = contentInternalController.getContentById("content999");

        assertNull(dto);
    }

    @Test
    @DisplayName("正常场景 - 更新内容状态")
    void testUpdateContentStatus_success() {
        doNothing().when(contentService).updateContentState("content001", 2);

        Boolean result = contentInternalController.updateContentStatus("content001", 2, "违规");

        assertTrue(result);
        verify(contentService).updateContentState("content001", 2);
    }

    @Test
    @DisplayName("正常场景 - 增加浏览量(CAS更新)")
    void testIncrementViewCount_success() {
        when(contentService.update(any(), any(LambdaUpdateWrapper.class))).thenReturn(true);

        Boolean result = contentInternalController.incrementViewCount("content001");

        assertTrue(result);
    }

    @Test
    @DisplayName("边界条件 - 增加浏览量(内容不存在)")
    void testIncrementViewCount_notFound() {
        when(contentService.update(any(), any(LambdaUpdateWrapper.class))).thenReturn(false);

        Boolean result = contentInternalController.incrementViewCount("content999");

        assertFalse(result);
    }
}
