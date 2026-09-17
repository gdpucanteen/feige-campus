package com.feige.web.controller.admin;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.CommonResult;
import com.feige.common.result.ErrorCode;
import com.feige.common.result.PageResult;
import com.feige.service.domain.social.entity.InviteCodeParticipant;
import com.feige.service.domain.social.service.SocialFeatureService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * AdminInviteCodeController 单元测试
 * 覆盖: 邀请码抽奖参与名单查询（含租户校验）
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("管理后台-邀请码抽奖控制器测试")
class AdminInviteCodeControllerTest extends AdminTestBase {

    @Mock
    private SocialFeatureService socialFeatureService;

    @InjectMocks
    private AdminInviteCodeController controller;

    @Test
    @DisplayName("参与名单-正常分页返回参与者及中奖标记")
    void testParticipants_success() {
        Page<InviteCodeParticipant> page = new Page<>(1, 10, 1);
        page.setRecords(List.of(new InviteCodeParticipant()
                .setLotteryId("L1").setUserId("u1").setIsWinner(1)));
        when(socialFeatureService.pageInviteCodeParticipants(eq("L1"), eq(1), eq(10), any()))
                .thenReturn(page);

        CommonResult<PageResult<InviteCodeParticipant>> result = controller.participants("L1", 1, 10);

        assertEquals(200, result.getCode());
        assertEquals(1, result.getData().getTotal());
        assertEquals(1, result.getData().getList().get(0).getIsWinner());
        verify(socialFeatureService).pageInviteCodeParticipants(eq("L1"), eq(1), eq(10), any());
    }

    @Test
    @DisplayName("参与名单-活动不存在时Service抛NOT_FOUND向上传递")
    void testParticipants_notFound() {
        when(socialFeatureService.pageInviteCodeParticipants(eq("missing"), anyInt(), anyInt(), any()))
                .thenThrow(new BusinessException(ErrorCode.NOT_FOUND, "邀请码抽奖活动不存在"));

        BusinessException ex = assertThrows(BusinessException.class,
                () -> controller.participants("missing", 1, 10));
        assertEquals(ErrorCode.NOT_FOUND.getCode(), ex.getCode());
    }

    @Test
    @DisplayName("参与名单-跨校访问时Service抛FORBIDDEN向上传递")
    void testParticipants_forbidden() {
        when(socialFeatureService.pageInviteCodeParticipants(eq("L2"), anyInt(), anyInt(), any()))
                .thenThrow(new BusinessException(ErrorCode.FORBIDDEN, "无权查看其他学校的抽奖活动"));

        BusinessException ex = assertThrows(BusinessException.class,
                () -> controller.participants("L2", 1, 10));
        assertEquals(ErrorCode.FORBIDDEN.getCode(), ex.getCode());
    }
}
