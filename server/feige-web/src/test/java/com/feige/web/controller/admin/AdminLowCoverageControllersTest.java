package com.feige.web.controller.admin;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.CommonResult;
import com.feige.common.result.ErrorCode;
import com.feige.service.domain.content.entity.Comment;
import com.feige.service.domain.content.entity.SensitiveWord;
import com.feige.service.domain.content.service.CommentService;
import com.feige.service.domain.content.service.SensitiveWordService;
import com.feige.service.domain.trade.entity.Secondhand;
import com.feige.service.domain.trade.service.SecondhandService;
import com.feige.service.domain.user.entity.Badge;
import com.feige.service.domain.user.entity.Vip;
import com.feige.service.domain.user.service.BadgeService;
import com.feige.service.domain.user.service.VipService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AdminLowCoverageControllersTest extends AdminTestBase {

    @Mock private SensitiveWordService sensitiveWordService;
    @Mock private CommentService commentService;
    @Mock private com.feige.service.domain.content.service.ContentService contentService;
    @Mock private BadgeService badgeService;
    @Mock private VipService vipService;
    @Mock private SecondhandService secondhandService;
    @Mock private BaseMapper<Secondhand> secondhandMapper;

    @InjectMocks private AdminSensitiveWordController sensitiveWordController;
    @InjectMocks private AdminCommentController commentController;
    @InjectMocks private AdminBadgeController badgeController;
    @InjectMocks private AdminVipController vipController;
    @InjectMocks private AdminSecondhandController secondhandController;

    @Test
    void sensitiveWordCrudMapsDtoDefaultsAndDelegates() {
        Page<SensitiveWord> page = new Page<>(2, 5);
        page.setRecords(List.of(new SensitiveWord().setWord("spam"))).setTotal(1);
        when(sensitiveWordService.pageWords(2, 5, "ad", 1, "sp")).thenReturn(page);
        assertEquals(200, sensitiveWordController.getWords(2, 5, "ad", 1, "sp").getCode());

        var dto = new AdminSensitiveWordController.SensitiveWordDTO();
        dto.setWord("  bad  ");
        dto.setCategory("adult");
        assertEquals(200, sensitiveWordController.addWord(dto).getCode());
        verify(sensitiveWordService).addWord(argThat(w -> "  bad  ".equals(w.getWord())
                && "adult".equals(w.getCategory()) && w.getState() == 1));

        dto.setState(0);
        assertEquals(200, sensitiveWordController.updateWord("w1", dto).getCode());
        verify(sensitiveWordService).updateWord(eq("w1"), argThat(w -> "w1".equals(w.getId()) && w.getState() == 0));
        assertEquals(200, sensitiveWordController.deleteWord("w1").getCode());

        var batch = new AdminSensitiveWordController.BatchImportRequest();
        batch.setWords(List.of("a", "b"));
        batch.setCategory("spam");
        when(sensitiveWordService.batchImport(batch.getWords(), "spam")).thenReturn(2);
        assertEquals(2, sensitiveWordController.batchImport(batch).getData());
    }

    @Test
    void commentAdminValidatesStateAndUsesCasUpdate() {
        Page<Comment> page = new Page<>(1, 10);
        page.setRecords(List.of(new Comment().setCommentId("c1"))).setTotal(1);
        when(commentService.page(any(Page.class), any())).thenReturn(page);
        assertEquals(200, commentController.getComments(1, 10, "content", "user", 0, "hello").getCode());

        assertThrows(BusinessException.class, () -> commentController.updateCommentState("c1", 2));
        // 收尾10修复: 先查评论，不存在直接 NOT_FOUND（不再走 update）
        when(commentService.getById("missing")).thenReturn(null);
        BusinessException missing = assertThrows(BusinessException.class,
                () -> commentController.updateCommentState("missing", 3));
        assertEquals(ErrorCode.NOT_FOUND.getCode(), missing.getCode());

        when(commentService.update(any())).thenReturn(true);
        // 下架: 0→3，同步递减帖子 commentNum
        Comment active = new Comment().setCommentId("c1").setContentId("p1").setCommentState(0);
        when(commentService.getById("c1")).thenReturn(active);
        assertEquals(200, commentController.updateCommentState("c1", 3).getCode());
        // 恢复: 3→0，同步递增帖子 commentNum
        Comment takenDown = new Comment().setCommentId("c1").setContentId("p1").setCommentState(3);
        when(commentService.getById("c1")).thenReturn(takenDown);
        assertEquals(200, commentController.updateCommentState("c1", 0).getCode());
        // 删除: 仅正常态 CAS 生效并递减计数
        when(commentService.getById("c1")).thenReturn(active);
        assertEquals(200, commentController.deleteComment("c1").getCode());
        verify(commentService, times(3)).update(any());
        verify(contentService, times(3)).update(any());
    }

    @Test
    void badgeAdminCoversListDefaultsAndAwardLifecycle() {
        Page<Badge> page = new Page<>(1, 20);
        page.setRecords(List.of(new Badge().setId("b1"))).setTotal(1);
        when(badgeService.page(any(Page.class), any())).thenReturn(page);
        assertEquals(200, badgeController.list(1, 20, "growth", 1).getCode());

        var dto = new AdminBadgeController.BadgeDTO();
        dto.setName("Helper");
        dto.setDescription("d");
        dto.setIcon("icon");
        dto.setCategory("growth");
        assertEquals(200, badgeController.create(dto).getCode());
        verify(badgeService).save(argThat(b -> "Helper".equals(b.getName()) && b.getSortOrder() == 0 && b.getState() == 1));

        dto.setSortOrder(4);
        dto.setState(0);
        assertEquals(200, badgeController.update("b1", dto).getCode());
        assertEquals(200, badgeController.toggleState("b1", 1).getCode());
        assertEquals(200, badgeController.delete("b1").getCode());
        assertEquals(200, badgeController.awardBadge("u1", "b1", "operator").getCode());
        assertEquals(200, badgeController.revokeBadge("u1", "b1").getCode());
        verify(badgeService).awardBadge("u1", "b1", "operator");
        verify(badgeService).revokeBadge("u1", "b1");
    }

    @Test
    void vipAdminClampsPagingAndReportsMissingUpdates() {
        Page<Vip> page = new Page<>(1, 100);
        page.setRecords(List.of(new Vip().setId("v1"))).setTotal(1);
        when(vipService.page(any(Page.class), any())).thenReturn(page);
        assertEquals(200, vipController.list(0, 500, 1, 2, "u1").getCode());

        var request = new AdminVipController.VipRequest();
        request.setUserId("u1");
        request.setVipType(1);
        request.setState(1);
        request.setStartTime(LocalDateTime.now().minusDays(1));
        request.setExpireTime(LocalDateTime.now().plusDays(30));
        when(vipService.save(any(Vip.class))).thenReturn(true);
        assertEquals(200, vipController.create(request).getCode());
        verify(vipService).save(argThat(v -> "u1".equals(v.getUserId()) && v.getVipType() == 1));

        when(vipService.updateById(any(Vip.class))).thenReturn(false, true);
        assertEquals(ErrorCode.NOT_FOUND.getCode(), vipController.update("v1", request).getCode());
        assertEquals(200, vipController.update("v1", request).getCode());
        when(vipService.removeById("v1")).thenReturn(false, true);
        assertEquals(ErrorCode.NOT_FOUND.getCode(), vipController.delete("v1").getCode());
        assertEquals(200, vipController.delete("v1").getCode());
    }

    @Test
    void secondhandAdminCoversFiltersDashboardAndArbitration() {
        Page<Secondhand> page = new Page<>(1, 10);
        page.setRecords(List.of(new Secondhand().setId("i1"))).setTotal(1);
        when(secondhandService.page(any(Page.class), any())).thenReturn(page);
        assertEquals(200, secondhandController.list(1, 10, null, 2, "book", "sell", 1).getCode());
        assertEquals(200, secondhandController.list(1, 10, null, -1, "", "", null).getCode());

        when(secondhandService.getBaseMapper()).thenReturn(secondhandMapper);
        // 审计P1租户隔离加固: updateStatus 先 getById 判存在（缺省 stub 返回正常在售商品）
        when(secondhandService.getById("i1")).thenReturn(new Secondhand());
        when(secondhandMapper.update(isNull(), any())).thenReturn(0, 1);
        assertThrows(BusinessException.class, () -> secondhandController.updateStatus("i1", 9));
        assertThrows(BusinessException.class, () -> secondhandController.updateStatus("i1", 2));
        assertEquals(200, secondhandController.updateStatus("i1", 2).getCode());
        when(secondhandService.getSecondhandDetail("i1")).thenReturn(new Secondhand().setId("i1"));
        assertEquals(200, secondhandController.detail("i1").getCode());
        when(secondhandService.getEscrowFundSummary()).thenReturn(Map.of("totalEscrow", BigDecimal.ONE));
        assertEquals(200, secondhandController.escrowFundSummary().getCode());

        when(secondhandService.count(any())).thenReturn(4L, 9L, 2L);
        when(secondhandMapper.selectMaps(any())).thenReturn(List.of(Map.of(
                "gmv", new BigDecimal("2.30"),
                "total_deals", 1L,
                "escrow_amount", new BigDecimal("1.10"),
                "escrow_count", 2L,
                "refund_pending", 0L)));
        CommonResult<Map<String, Object>> dashboard = secondhandController.dashboard(1);
        assertEquals(200, dashboard.getCode());
        assertEquals(2, dashboard.getData().get("escrowCount"));
        assertEquals(1L, dashboard.getData().get("totalDeals"));

        assertEquals(200, secondhandController.arbitrationList(1, 10, null, 1).getCode());
        // E2-1修复: Controller 透传 SecurityUtils 当前用户（单测无安全上下文 → null）
        // 审计P1(租户隔离): forceRelease/forceRefund 先 getById 校验商品存在与本校
        when(secondhandService.getById("i1")).thenReturn(new Secondhand());
        doNothing().when(secondhandService).adminForceRelease("i1", null);
        doNothing().when(secondhandService).adminForceRefund("i1", null);
        assertEquals(200, secondhandController.forceRelease("i1").getCode());
        assertEquals(200, secondhandController.forceRefund("i1").getCode());
        verify(secondhandService).adminForceRelease("i1", null);
        verify(secondhandService).adminForceRefund("i1", null);
    }
}
