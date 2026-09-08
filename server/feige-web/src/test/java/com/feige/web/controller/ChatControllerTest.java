package com.feige.web.controller;

import com.feige.common.exception.BusinessException;
import com.feige.common.result.CommonResult;
import com.feige.service.domain.social.entity.Chat;
import com.feige.service.domain.social.service.ChatService;
import com.feige.web.dto.ChatSendDTO;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.*;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("私信控制器测试")
class ChatControllerTest {

    @InjectMocks
    private ChatController chatController;

    @Mock
    private ChatService chatService;

    @Mock
    private HttpServletRequest request;

    private ChatSendDTO buildValidDTO() {
        ChatSendDTO dto = new ChatSendDTO();
        dto.setReceiverId("user002");
        dto.setMessageContent("你好");
        return dto;
    }

    @Test
    @DisplayName("正常场景 - 发送消息成功")
    void testSend_success() {
        when(request.getAttribute("userId")).thenReturn("user001");
        Chat sentChat = new Chat();
        sentChat.setSenderId("user001");
        sentChat.setReceiverId("user002");
        when(chatService.sendMessage(any(Chat.class))).thenReturn(sentChat);

        CommonResult<Chat> result = chatController.send(buildValidDTO(), request);

        assertEquals(200, result.getCode());
        verify(chatService).sendMessage(any(Chat.class));
    }

    @Test
    @DisplayName("参数校验 - 不能给自己发消息")
    void testSend_toSelf_throwsException() {
        when(request.getAttribute("userId")).thenReturn("user001");

        ChatSendDTO dto = buildValidDTO();
        dto.setReceiverId("user001");

        assertThrows(BusinessException.class, () -> chatController.send(dto, request));
    }

    @Test
    @DisplayName("正常场景 - 获取消息列表")
    void testMessages_success() {
        when(request.getAttribute("userId")).thenReturn("user001");
        var page = new com.baomidou.mybatisplus.extension.plugins.pagination.Page<Chat>(1, 10);
        when(chatService.pageMessages(1, 10, "user001", "user002")).thenReturn(page);

        CommonResult<?> result = chatController.messages(1, 10, "user002", request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("正常场景 - 标记已读")
    void testMarkAsRead_success() {
        when(request.getAttribute("userId")).thenReturn("user001");
        doNothing().when(chatService).markAsRead("user001", "user002");

        CommonResult<Void> result = chatController.markAsRead("user002", request);

        assertEquals(200, result.getCode());
        verify(chatService).markAsRead("user001", "user002");
    }

    @Test
    @DisplayName("正常场景 - 获取会话列表")
    void testChatList_success() {
        when(request.getAttribute("userId")).thenReturn("user001");
        var page = new com.baomidou.mybatisplus.extension.plugins.pagination.Page<Chat>(1, 20);
        when(chatService.getChatList("user001", 1, 20)).thenReturn(page);

        CommonResult<?> result = chatController.chatList(1, 20, request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("边界条件 - 消息列表为空")
    void testMessages_empty() {
        when(request.getAttribute("userId")).thenReturn("user001");
        var page = new com.baomidou.mybatisplus.extension.plugins.pagination.Page<Chat>(1, 10);
        page.setTotal(0);
        when(chatService.pageMessages(1, 10, "user001", "user002")).thenReturn(page);

        CommonResult<?> result = chatController.messages(1, 10, "user002", request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("边界条件 - 会话列表为空")
    void testChatList_empty() {
        when(request.getAttribute("userId")).thenReturn("user001");
        var page = new com.baomidou.mybatisplus.extension.plugins.pagination.Page<Chat>(1, 20);
        page.setTotal(0);
        when(chatService.getChatList("user001", 1, 20)).thenReturn(page);

        CommonResult<?> result = chatController.chatList(1, 20, request);

        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("边界条件 - 自定义分页参数")
    void testMessages_customPaging() {
        when(request.getAttribute("userId")).thenReturn("user001");
        var page = new com.baomidou.mybatisplus.extension.plugins.pagination.Page<Chat>(2, 50);
        when(chatService.pageMessages(2, 50, "user001", "user003")).thenReturn(page);

        CommonResult<?> result = chatController.messages(2, 50, "user003", request);

        assertEquals(200, result.getCode());
    }

    // ==================== 撤回/删除会话 (收尾修复) ====================

    @Test
    @DisplayName("撤回消息-正常应调用service并返回成功")
    void testRecall_success() {
        when(request.getAttribute("userId")).thenReturn("user001");
        when(chatService.recallMessage("msg001", "user001")).thenReturn(true);

        CommonResult<Void> result = chatController.recall("msg001", request);

        assertEquals(200, result.getCode());
        verify(chatService).recallMessage("msg001", "user001");
    }

    @Test
    @DisplayName("撤回消息-未登录应抛UNAUTHORIZED")
    void testRecall_unauthenticated() {
        when(request.getAttribute("userId")).thenReturn(null);

        assertThrows(BusinessException.class, () -> chatController.recall("msg001", request));
        verify(chatService, never()).recallMessage(anyString(), anyString());
    }

    @Test
    @DisplayName("删除会话-正常应调用service(chatType/orderId为兼容参数)")
    void testDelete_success() {
        when(request.getAttribute("userId")).thenReturn("user001");

        CommonResult<Void> result = chatController.delete("user002", "taskChat", "order001", request);

        assertEquals(200, result.getCode());
        verify(chatService).deleteConversation("user001", "user002");
    }

    @Test
    @DisplayName("删除会话-未登录应抛UNAUTHORIZED")
    void testDelete_unauthenticated() {
        when(request.getAttribute("userId")).thenReturn(null);

        assertThrows(BusinessException.class,
                () -> chatController.delete("user002", null, null, request));
        verify(chatService, never()).deleteConversation(anyString(), anyString());
    }
}
