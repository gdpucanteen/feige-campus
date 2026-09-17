package com.feige.service;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.exception.BusinessException;
import com.feige.service.config.BusinessMetrics;
import com.feige.service.domain.ai.service.EsSearchService;
import com.feige.service.domain.content.service.BlockRecordService;
import com.feige.service.domain.content.service.InformService;
import com.feige.service.domain.payment.service.PaymentCompensationService;
import com.feige.service.domain.payment.service.PaymentService;
import com.feige.service.domain.payment.service.WalletService;
import com.feige.service.domain.social.service.WeChatSubscribeService;
import com.feige.service.domain.trade.entity.Secondhand;
import com.feige.service.domain.trade.entity.SecondhandFavorite;
import com.feige.service.domain.trade.entity.SecondhandViewHistory;
import com.feige.service.domain.trade.entity.SecondhandWant;
import com.feige.service.domain.trade.mapper.SecondhandFavoriteMapper;
import com.feige.service.domain.trade.mapper.SecondhandMapper;
import com.feige.service.domain.trade.mapper.SecondhandViewHistoryMapper;
import com.feige.service.domain.trade.mapper.SecondhandWantMapper;
import com.feige.service.domain.trade.service.SecondhandService;
import com.feige.service.domain.trade.service.impl.SecondhandServiceImpl;
import com.feige.service.domain.user.entity.User;
import com.feige.service.domain.user.service.UserService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 二手模块 P0 能力补齐单元测试（对标 audit-findings/pm-secondhand.md P0-6/P0-8/P0-9 + 信息丰富度）
 *
 * 覆盖:
 *  - P0-6 收藏落库（DB 事实源 + Redis 计数缓存 + 并发唯一键兜底）
 *  - P0-8 退款凭证（evidenceUrls 校验/序列化/落库）
 *  - P0-9 客服介入（escrowState 3→4 CAS + 双方校验 + 管理端仲裁退款衔接）
 *  - 划线原价 originPrice / 可议价 negotiable 透传（发布校验 + 转卖预填）
 *  - 浏览历史（异步 UPSERT 静默失败 + 倒序去重分页）
 *  - 相似推荐（同分类+价格带±50% 排除自身）
 *  - 卖家主页聚合（在售/已售/好评率 + 用户名片降级）
 *  - 发布违禁品/敏感词原因携带具体词
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class SecondhandServiceP0EnhancementTest extends MybatisPlusTestBase {
    @Mock SecondhandMapper mapper;
    @Mock SecondhandFavoriteMapper favoriteMapper;
    @Mock SecondhandViewHistoryMapper viewHistoryMapper;
    @Mock SecondhandWantMapper wantMapper;
    @Mock StringRedisTemplate redis;
    @Mock ValueOperations<String, String> values;
    @Mock WalletService wallet;
    @Mock PaymentCompensationService compensation;
    @Mock PaymentService payment;
    @Mock WeChatSubscribeService subscribe;
    @Mock BlockRecordService block;
    @Mock InformService inform;
    @Mock BusinessMetrics metrics;
    @Mock EsSearchService search;
    @Mock UserService userService;

    private SecondhandServiceImpl service;

    @BeforeEach
    void setUp() {
        service = spy(new SecondhandServiceImpl(redis, wallet, compensation, payment, subscribe, block, inform, metrics));
        ReflectionTestUtils.setField(service, "baseMapper", mapper);
        ReflectionTestUtils.setField(service, "esSearchService", search);
        ReflectionTestUtils.setField(service, "favoriteMapper", favoriteMapper);
        ReflectionTestUtils.setField(service, "viewHistoryMapper", viewHistoryMapper);
        ReflectionTestUtils.setField(service, "wantMapper", wantMapper);
        ReflectionTestUtils.setField(service, "userService", userService);
        lenient().when(redis.opsForValue()).thenReturn(values);
        lenient().when(mapper.selectPage(any(), any())).thenAnswer(inv -> inv.getArgument(0));
        lenient().when(mapper.selectList(any())).thenReturn(List.of());
    }

    // ==================== P0-6: 收藏落库 ====================

    @Test
    void wantItemIsIdempotentAndReturnsLatestCount() {
        Secondhand item = new Secondhand().setId("i1").setPublisherId("seller").setOrderState(0);
        when(mapper.selectById("i1")).thenReturn(item);
        when(wantMapper.selectOne(any())).thenReturn(null, new SecondhandWant().setUserId("buyer").setItemId("i1"));
        when(wantMapper.insert(any(SecondhandWant.class))).thenReturn(1);
        when(wantMapper.selectCount(any())).thenReturn(1L);

        assertEquals(1L, service.wantItem("i1", "buyer"));
        assertEquals(1L, service.wantItem("i1", "buyer"));
        verify(wantMapper, times(2)).selectOne(any());
        verify(wantMapper, times(1)).insert(any(SecondhandWant.class));
        verify(wantMapper, times(2)).selectCount(any());
    }

    @Test
    void wantItemRejectsOwnAndUnavailableItems() {
        when(mapper.selectById("own")).thenReturn(new Secondhand().setId("own").setPublisherId("u1").setOrderState(0));
        assertThrows(BusinessException.class, () -> service.wantItem("own", "u1"));

        when(mapper.selectById("sold")).thenReturn(new Secondhand().setId("sold").setPublisherId("seller").setOrderState(2));
        assertThrows(BusinessException.class, () -> service.wantItem("sold", "buyer"));
    }

    @Test
    void toggleFavoriteFallsBackToIdempotentWhenUniqueKeyCollides() {
        Secondhand item = new Secondhand().setId("i1").setPublisherId("seller").setOrderState(0);
        when(mapper.selectById("i1")).thenReturn(item);
        when(favoriteMapper.delete(any(LambdaQueryWrapper.class))).thenReturn(0);
        // 并发双击收藏: DELETE 均未命中，第二次 INSERT 唯一键冲突 → 幂等返回"已收藏"
        when(favoriteMapper.insert(any(SecondhandFavorite.class)))
                .thenReturn(1)
                .thenThrow(new org.springframework.dao.DuplicateKeyException("uk"));
        assertTrue(service.toggleFavorite("i1", "u1"));
        assertTrue(service.toggleFavorite("i1", "u1"));
        verify(favoriteMapper, times(2)).insert(any(SecondhandFavorite.class));
    }

    @Test
    void favoriteCountCacheFailureDoesNotAffectFavoriteFlow() {
        Secondhand item = new Secondhand().setId("i1").setPublisherId("seller").setOrderState(0);
        when(mapper.selectById("i1")).thenReturn(item);
        when(favoriteMapper.delete(any(LambdaQueryWrapper.class))).thenReturn(0);
        when(favoriteMapper.insert(any(SecondhandFavorite.class))).thenReturn(1);
        // Redis 计数缓存故障（increment 抛异常）不影响收藏主流程
        doThrow(new IllegalStateException("redis down")).when(values).increment(anyString(), anyLong());
        assertTrue(service.toggleFavorite("i1", "u1"));
        verify(favoriteMapper).insert(any(SecondhandFavorite.class));
    }

    @Test
    void countItemFavoritesReadsDbSourceOfTruth() {
        when(favoriteMapper.selectCount(any())).thenReturn(7L);
        assertEquals(7L, service.countItemFavorites("i1"));
        when(favoriteMapper.selectCount(any())).thenReturn(null);
        assertEquals(0L, service.countItemFavorites("i1"));
    }

    // ==================== 划线原价 + 可议价标签 ====================

    @Test
    void publishPersistsOriginPriceAndNormalizesNegotiable() {
        var command = new SecondhandService.PublishCommand(
                "seller", 1, "机械键盘", "95新", "a", "b", "code", "contact", null, null,
                new BigDecimal("99.00"), "数码电子", 1, null,
                new BigDecimal("199.00"), 1);
        when(mapper.insert(any(Secondhand.class))).thenReturn(1);
        Secondhand created = service.publishSecondhand(command);
        assertEquals(new BigDecimal("199.00"), created.getOriginPrice());
        assertEquals(1, created.getNegotiable());

        // negotiable 传 0 / null 归一化为 0
        var plain = new SecondhandService.PublishCommand(
                "seller", 1, "旧书", "无笔记", "a", "b", "code", "contact", null, null,
                BigDecimal.TEN, "图书教材", 2, null, null, 0);
        service.publishSecondhand(plain);
        ArgumentCaptor<Secondhand> captor = ArgumentCaptor.forClass(Secondhand.class);
        verify(mapper, times(2)).insert(captor.capture());
        assertEquals(0, captor.getAllValues().get(1).getNegotiable());
        assertNull(captor.getAllValues().get(1).getOriginPrice());
    }

    @Test
    void publishRejectsNonPositiveOriginPrice() {
        var command = new SecondhandService.PublishCommand(
                "seller", 1, "键盘", "ok", "a", "b", "code", "contact", null, null,
                BigDecimal.TEN, "数码电子", 1, null, BigDecimal.ZERO, 1);
        BusinessException ex = assertThrows(BusinessException.class, () -> service.publishSecondhand(command));
        assertTrue(ex.getMessage().contains("划线原价"));
    }

    @Test
    void resellCommandCarriesOriginPriceAndNegotiable() {
        Secondhand original = new Secondhand().setId("old").setPublisherId("seller")
                .setOrderCost(new BigDecimal("100.00")).setOriginPrice(new BigDecimal("299.00"))
                .setNegotiable(1);
        when(mapper.selectById("old")).thenReturn(original);
        var cmd = service.createResellCommand("old", "seller");
        assertEquals(new BigDecimal("80.00"), cmd.orderCost());
        assertEquals(new BigDecimal("299.00"), cmd.originPrice());
        assertEquals(1, cmd.negotiable());
    }

    @Test
    void publishRejectionMessagesCarryTheSpecificWord() {
        // 违禁品: 消息携带具体违禁词（前端可直接展示）
        var prohibited = new SecondhandService.PublishCommand(
                "seller", 1, "出电动车电池", "safe", "a", "b", "code", "contact", null, null,
                BigDecimal.TEN, "其他", 1, null, null, null);
        BusinessException ex1 = assertThrows(BusinessException.class, () -> service.publishSecondhand(prohibited));
        assertTrue(ex1.getMessage().contains("电动车电池"));
        // 敏感词: 消息携带命中词
        var sensitive = new SecondhandService.PublishCommand(
                "seller", 1, "出书", "加微信详聊", "a", "b", "code", "contact", null, null,
                BigDecimal.TEN, "图书教材", 1, null, null, null);
        BusinessException ex2 = assertThrows(BusinessException.class, () -> service.publishSecondhand(sensitive));
        assertTrue(ex2.getMessage().contains("加微信"));
    }

    // ==================== P0-8: 退款凭证 ====================

    @Test
    void requestRefundStoresEvidenceJsonThroughCas() {
        Secondhand item = new Secondhand().setId("i1").setApplicantId("buyer").setPublisherId("seller")
                .setOrderState(2).setEscrowState(0);
        when(mapper.selectById("i1")).thenReturn(item);
        when(mapper.update(isNull(), any())).thenReturn(1);

        service.requestRefund("i1", "buyer", "与描述不符",
                List.of("https://oss.example.com/e1.jpg", "https://oss.example.com/e2.jpg"));

        ArgumentCaptor<LambdaUpdateWrapper> captor = ArgumentCaptor.forClass(LambdaUpdateWrapper.class);
        verify(mapper).update(isNull(), captor.capture());
        assertTrue(captor.getValue().getSqlSet().contains("refund_evidence"));
        assertTrue(captor.getValue().getSqlSet().contains("appeal_reason"));
    }

    @Test
    void requestRefundLegacyThreeArgSignatureStillWorksWithoutEvidence() {
        Secondhand item = new Secondhand().setId("i1").setApplicantId("buyer").setPublisherId("seller")
                .setOrderState(2).setEscrowState(0);
        when(mapper.selectById("i1")).thenReturn(item);
        when(mapper.update(isNull(), any())).thenReturn(1);
        service.requestRefund("i1", "buyer", "不想要了");
        ArgumentCaptor<LambdaUpdateWrapper> captor = ArgumentCaptor.forClass(LambdaUpdateWrapper.class);
        verify(mapper).update(isNull(), captor.capture());
        // 未上传凭证时不写 refund_evidence 列
        assertFalse(captor.getValue().getSqlSet().contains("refund_evidence"));
    }

    @Test
    void requestRefundRejectsMoreThanSixEvidenceUrls() {
        assertThrows(BusinessException.class, () -> service.requestRefund("i1", "buyer", "reason",
                List.of("a", "b", "c", "d", "e", "f", "g")));
    }

    // ==================== P0-9: 客服介入（仲裁） ====================

    @Test
    void arbitrationAcceptsBothBuyerAndSellerAndAppendsReason() {
        Secondhand item = new Secondhand().setId("i1").setApplicantId("buyer").setPublisherId("seller")
                .setOrderTitle("相机").setEscrowState(3).setAppealReason("与描述不符");
        when(mapper.selectById("i1")).thenReturn(item);
        when(mapper.update(isNull(), any())).thenReturn(1);

        // 卖家申请介入（买家已发起退款）
        service.requestArbitration("i1", "seller", "买家恶意退款");
        ArgumentCaptor<LambdaUpdateWrapper> captor = ArgumentCaptor.forClass(LambdaUpdateWrapper.class);
        verify(mapper).update(isNull(), captor.capture());
        String sqlSet = captor.getValue().getSqlSet();
        assertTrue(sqlSet.contains("escrow_state"));
        assertTrue(sqlSet.contains("appeal_reason"));
        assertTrue(sqlSet.contains("appeal_time"));
        // 通知对方（申请人为卖家 → 通知买家）
        verify(subscribe).sendFinishRemind(eq("buyer"), contains("相机"), contains("客服介入"), anyString());
    }

    @Test
    void arbitrationRejectsOutsidersWrongStateAndCasMiss() {
        Secondhand item = new Secondhand().setId("i1").setApplicantId("buyer").setPublisherId("seller")
                .setEscrowState(0);
        when(mapper.selectById("i1")).thenReturn(item);
        // 非交易双方
        assertThrows(BusinessException.class, () -> service.requestArbitration("i1", "stranger", "reason"));
        // escrowState=0（托管中，尚未进入退款申请）不可直接仲裁
        assertThrows(BusinessException.class, () -> service.requestArbitration("i1", "buyer", "reason"));
        // 理由为空
        item.setEscrowState(3);
        assertThrows(BusinessException.class, () -> service.requestArbitration("i1", "buyer", " "));
        // CAS 未命中（并发状态已变更）
        when(mapper.update(isNull(), any())).thenReturn(0);
        assertThrows(BusinessException.class, () -> service.requestArbitration("i1", "buyer", "reason"));
        // 商品不存在
        when(mapper.selectById("missing")).thenReturn(null);
        assertThrows(BusinessException.class, () -> service.requestArbitration("missing", "buyer", "reason"));
    }

    @Test
    void arbitrationNotificationFailureDoesNotRollBack() {
        Secondhand item = new Secondhand().setId("i1").setApplicantId("buyer").setPublisherId("seller")
                .setOrderTitle("吉他").setEscrowState(3);
        when(mapper.selectById("i1")).thenReturn(item);
        when(mapper.update(isNull(), any())).thenReturn(1);
        doThrow(new IllegalStateException("notify down")).when(subscribe)
                .sendFinishRemind(anyString(), anyString(), anyString(), anyString());
        // 买家申请 → 通知卖家失败仅记日志，不抛异常
        assertDoesNotThrow(() -> service.requestArbitration("i1", "buyer", "协商不一致"));
        verify(subscribe).sendFinishRemind(eq("seller"), contains("吉他"), anyString(), anyString());
    }

    @Test
    void adminForceRefundNowConsumesArbitrationState() {
        // P0-9 衔接 + V3-R1-1修复: 仲裁单(escrowState=4)可被管理端定责退款 —
        // 走管理侧仲裁通道（3 参重载放行 escrow=4），用户侧通道仍拒绝 4
        Secondhand arbitrated = new Secondhand().setId("i1").setEscrowState(4)
                .setOrderPayNumber("pay").setOrderCost(BigDecimal.ONE).setStateBeforeRefund(0);
        when(mapper.selectById("i1")).thenReturn(arbitrated);
        when(mapper.update(isNull(), any())).thenReturn(1);
        when(payment.refundWithOrderNum(BigDecimal.ONE, "pay", true)).thenReturn(1);
        service.adminForceRefund("i1", "admin001");
        verify(payment).refundWithOrderNum(BigDecimal.ONE, "pay", true);

        // V3-R1-2配套: 渠道退款未受理(返回0=金额与实付不一致/无可退余额) —
        // 不得把 escrow 置"已退款"，抛业务异常保持仲裁态
        reset(payment);
        when(payment.refundWithOrderNum(BigDecimal.ONE, "pay", true)).thenReturn(0);
        when(mapper.update(isNull(), any())).thenReturn(1);
        assertThrows(BusinessException.class, () -> service.adminForceRefund("i1", "admin001"));
        verify(payment, never()).refundWithOrderNum(any(BigDecimal.class), anyString());
    }

    @Test
    void adminForceRefundRejectsMissingPayNumberWithoutFakeRefundedState() {
        // V4-R1-3: 无支付单号时与 approveRefund 对齐显式拒绝 —
        // 原实现跳过渠道退款仍把 escrow 置 2(已退款) 制造假退款态，现抛业务异常转人工核对资金
        Secondhand noPayNumber = new Secondhand().setId("i2").setEscrowState(4)
                .setOrderCost(BigDecimal.ONE).setStateBeforeRefund(0);
        when(mapper.selectById("i2")).thenReturn(noPayNumber);

        BusinessException ex = assertThrows(BusinessException.class, () -> service.adminForceRefund("i2", "admin001"));
        assertTrue(ex.getMessage().contains("无支付单号"));
        assertTrue(ex.getMessage().contains("人工核对"));

        // 托管中(0) 同样拒绝
        Secondhand escrowZero = new Secondhand().setId("i3").setEscrowState(0).setOrderCost(BigDecimal.ONE);
        when(mapper.selectById("i3")).thenReturn(escrowZero);
        assertThrows(BusinessException.class, () -> service.adminForceRefund("i3", "admin001"));

        // 不落任何状态写入、不发起渠道退款
        verify(mapper, never()).update(isNull(), any());
        verify(payment, never()).refundWithOrderNum(any(BigDecimal.class), any(), anyBoolean());
    }

    @Test
    void autoApproveRefundHasSchedulerLockWithUniqueName() {
        // V4-R1-6: 资金链路定时任务必须带 ShedLock（对齐 retryCancelledRefunds/PaymentScheduledTasks 惯例），
        // 锁名唯一、与全仓既有锁名无冲突
        java.lang.reflect.Method method;
        try {
            method = com.feige.service.domain.trade.service.impl.SecondhandServiceImpl.class
                    .getMethod("autoApproveRefund");
        } catch (NoSuchMethodException e) {
            throw new AssertionError(e);
        }
        var lock = method.getAnnotation(net.javacrumbs.shedlock.spring.annotation.SchedulerLock.class);
        assertNotNull(lock, "autoApproveRefund 缺少 @SchedulerLock");
        assertEquals("secondhandAutoApproveRefund", lock.name());
        assertNotNull(lock.lockAtMostFor());
        assertNotNull(lock.lockAtLeastFor());
    }

    // ==================== 浏览历史 ====================

    @Test
    void recordViewHistoryUpsertsQuietlyAndSkipsBlankInput() {
        service.recordViewHistory("i1", "u1");
        verify(viewHistoryMapper).upsert(anyString(), eq("u1"), eq("i1"), any(LocalDateTime.class));
        // UPSERT 失败仅记日志（详情主流程不受影响）
        when(viewHistoryMapper.upsert(anyString(), anyString(), anyString(), any()))
                .thenThrow(new IllegalStateException("db down"));
        assertDoesNotThrow(() -> service.recordViewHistory("i1", "u1"));
        // 空参数直接跳过
        service.recordViewHistory(null, "u1");
        service.recordViewHistory("i1", null);
        service.recordViewHistory("", "");
        verify(viewHistoryMapper, times(2)).upsert(anyString(), anyString(), anyString(), any());
    }

    @Test
    void pageUserViewHistoryOrdersByRecentViewAndSkipsMissingItems() {
        Page<SecondhandViewHistory> historyPage = new Page<>(1, 10);
        historyPage.setRecords(List.of(
                new SecondhandViewHistory().setItemId("i2").setViewTime(LocalDateTime.now().minusHours(1)),
                new SecondhandViewHistory().setItemId("i1").setViewTime(LocalDateTime.now().minusDays(1)),
                new SecondhandViewHistory().setItemId("i3").setViewTime(LocalDateTime.now().minusDays(2))));
        historyPage.setTotal(3);
        when(viewHistoryMapper.selectPage(any(), any())).thenReturn(historyPage);
        // i3 已被删除 → 跳过；顺序保持历史倒序
        doReturn(List.of(
                new Secondhand().setId("i1").setOrderTitle("old"),
                new Secondhand().setId("i2").setOrderTitle("recent"))).when(service).list(any(LambdaQueryWrapper.class));
        Page<Secondhand> result = service.pageUserViewHistory(1, 10, "u1");
        assertEquals(3, result.getTotal());
        assertEquals(2, result.getRecords().size());
        assertEquals("i2", result.getRecords().get(0).getId());
        assertEquals("i1", result.getRecords().get(1).getId());
    }

    // ==================== 相似推荐 ====================

    @Test
    void similarItemsQuerySameCategoryPriceBandExcludingSelf() {
        Secondhand current = new Secondhand().setId("self").setOrderKind("数码电子")
                .setOrderCost(new BigDecimal("100.00")).setOrderState(0);
        when(mapper.selectById("self")).thenReturn(current);
        doReturn(List.of(new Secondhand().setId("other"))).when(service).list(any(LambdaQueryWrapper.class));
        List<Secondhand> similar = service.getSimilarItems("self", 6);
        assertEquals(1, similar.size());

        ArgumentCaptor<LambdaQueryWrapper> captor = ArgumentCaptor.forClass(LambdaQueryWrapper.class);
        verify(service).list(captor.capture());
        String sql = captor.getValue().getSqlSegment();
        assertTrue(sql.contains("order_kind"));
        // 排除自身 + 价格带 [50, 150]
        assertTrue(sql.contains("<>"));
        assertTrue(sql.contains(">="));
        assertTrue(sql.contains("<="));
        assertTrue(sql.contains("LIMIT 6"));
    }

    @Test
    void similarItemsClampSizeAndFallBackWhenPriceMissing() {
        Secondhand noPrice = new Secondhand().setId("self").setOrderKind("图书教材").setOrderCost(null);
        when(mapper.selectById("self")).thenReturn(noPrice);
        doReturn(List.of()).when(service).list(any(LambdaQueryWrapper.class));
        service.getSimilarItems("self", 100);
        ArgumentCaptor<LambdaQueryWrapper> captor = ArgumentCaptor.forClass(LambdaQueryWrapper.class);
        verify(service, times(1)).list(captor.capture());
        String firstSql = captor.getAllValues().get(0).getSqlSegment();
        // size 越界收敛至 50；无价格时无价格带条件
        assertTrue(firstSql.contains("LIMIT 50"));
        assertFalse(firstSql.contains(">="));

        // size 下限收敛至 1（注意: 第二次 verify 需用全新 captor，避免多轮 verify 的捕获值累积错位）
        service.getSimilarItems("self", 0);
        ArgumentCaptor<LambdaQueryWrapper> secondCaptor = ArgumentCaptor.forClass(LambdaQueryWrapper.class);
        verify(service, times(2)).list(secondCaptor.capture());
        String secondSql = secondCaptor.getAllValues().get(1).getSqlSegment();
        assertTrue(secondSql.contains("LIMIT 1"));
    }

    @Test
    void similarItemsRejectMissingItem() {
        when(mapper.selectById("missing")).thenReturn(null);
        assertThrows(BusinessException.class, () -> service.getSimilarItems("missing", 6));
    }

    // ==================== 卖家主页 ====================

    @Test
    void sellerProfileAggregatesCountsCreditAndUserInfo() {
        User seller = new User();
        seller.setNickName("肥哥");
        seller.setHeadimgUrl("https://oss.example.com/a.png");
        seller.setCreateTime(LocalDateTime.now().minusDays(30));
        when(userService.getById("seller")).thenReturn(seller);
        // 第一次 count = 在售数，第二次 count = 已售数
        when(mapper.selectCount(any())).thenReturn(5L, 2L);
        // getSellerCredit 聚合: 1 单成交，买家评分 5
        Secondhand deal = new Secondhand().setId("d1").setEscrowState(1).setOrderBuyerRating(5);
        doReturn(List.of(deal)).when(service).list(any(LambdaQueryWrapper.class));

        var profile = service.getSellerProfile("seller");
        assertEquals("seller", profile.get("userId"));
        assertEquals("肥哥", profile.get("nickname"));
        assertEquals("https://oss.example.com/a.png", profile.get("avatar"));
        assertEquals(5L, profile.get("onSaleCount"));
        assertEquals(2L, profile.get("soldCount"));
        assertEquals(1, profile.get("totalDeals"));
        assertEquals(100.0, profile.get("goodRate"));
        assertEquals(5.0, profile.get("avgRating"));
        assertTrue(((Number) profile.get("registeredDays")).longValue() >= 30);
    }

    @Test
    void sellerProfileDegradesGracefullyWhenUserLookupFails() {
        when(userService.getById("ghost")).thenThrow(new IllegalStateException("user svc down"));
        when(mapper.selectCount(any())).thenReturn(1L, 0L);
        doReturn(List.of()).when(service).list(any(LambdaQueryWrapper.class));
        var profile = service.getSellerProfile("ghost");
        assertEquals("ghost", profile.get("userId"));
        assertFalse(profile.containsKey("nickname"));
        assertEquals(1L, profile.get("onSaleCount"));
        assertEquals(0L, profile.get("soldCount"));
    }

    @Test
    void pageSellerItemsOnlyExposesOnSaleItems() {
        Page<Secondhand> page = new Page<>(1, 10);
        page.setRecords(List.of(new Secondhand().setId("on-sale")));
        when(mapper.selectPage(any(), any())).thenReturn(page);
        assertEquals("on-sale", service.pageSellerItems("seller", 1, 10).getRecords().get(0).getId());
        ArgumentCaptor<LambdaQueryWrapper> captor = ArgumentCaptor.forClass(LambdaQueryWrapper.class);
        verify(mapper).selectPage(any(), captor.capture());
        String sql = captor.getValue().getSqlSegment();
        assertTrue(sql.contains("publisher_id"));
        assertTrue(sql.contains("order_state"));
    }
}
