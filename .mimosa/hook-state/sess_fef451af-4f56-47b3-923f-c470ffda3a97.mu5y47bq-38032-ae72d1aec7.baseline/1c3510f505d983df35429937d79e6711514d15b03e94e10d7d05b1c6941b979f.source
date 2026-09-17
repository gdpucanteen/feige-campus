package com.feige.service;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.feige.common.exception.BusinessException;
import com.feige.service.domain.content.service.ContentService;
import com.feige.service.domain.social.entity.LotteryActivity;
import com.feige.service.domain.social.entity.LotteryParticipant;
import com.feige.service.domain.social.entity.LotteryPrize;
import com.feige.service.domain.social.mapper.LotteryActivityMapper;
import com.feige.service.domain.social.mapper.LotteryParticipantMapper;
import com.feige.service.domain.social.mapper.LotteryPrizeMapper;
import com.feige.service.domain.social.service.impl.LotteryServiceImpl;
import com.feige.service.mq.MessageProducer;
import com.feige.service.mq.NotificationMessage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.mockito.MockedStatic;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * V41 抽奖自动开奖 + 领奖核销 单元测试 — 纯 Mockito（沿用 LotteryCoverage2Test 构造方式）
 *
 * 覆盖:
 *  - autoDrawDueLotteries: 到期扫描触发/无到期抽奖空转/人数不足按既有语义跳过/重复开奖幂等(CAS 0)
 *    /系统性异常上抛整批回滚（V7-R1-3）/核销码撞码唯一索引换码重试（V7-R1-7 加固）
 *  - 开奖核销码签发: 中奖者逐个写入 6 位核销码 + 中奖通知携带核销码（remind 管线生产者）
 *  - verifyPrizeByCode: 码格式/码不匹配/CAS 防重复核销/非中奖记录/权限(创建者/管理员/陌生人)
 *  - getMyResult: 中奖者见码（存量无码懒生成）/未中奖不见码
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class LotteryAutoDrawVerifyTest extends MybatisPlusTestBase {

    @Mock private LotteryActivityMapper mapper;
    @Mock private LotteryPrizeMapper prizeMapper;
    @Mock private LotteryParticipantMapper participantMapper;
    @Mock private ContentService contentService;
    @Mock private MessageProducer messageProducer;

    private LotteryServiceImpl service;
    private MockedStatic<com.feige.common.security.SecurityUtils> securityMock;

    @BeforeEach
    void setUp() {
        service = spy(new LotteryServiceImpl(prizeMapper, participantMapper, contentService));
        ReflectionTestUtils.setField(service, "baseMapper", mapper);
        ReflectionTestUtils.setField(service, "messageProducer", messageProducer);
    }

    @AfterEach
    void tearDown() {
        if (securityMock != null) {
            securityMock.close();
            securityMock = null;
        }
    }

    private LotteryActivity dueActivity() {
        return new LotteryActivity()
                .setLotteryId("L1")
                .setContentId("c1")
                .setSchoolId(1)
                .setUserId("owner1")
                .setState(0)
                .setMinParticipants(1)
                .setDeadline(LocalDateTime.now().minusMinutes(5));
    }

    private LotteryParticipant participant(String id, String userId) {
        return new LotteryParticipant()
                .setId(id)
                .setLotteryId("L1")
                .setUserId(userId)
                .setIsWinner(0)
                .setSchoolId(1);
    }

    private LotteryPrize prize(int winnerCount) {
        return new LotteryPrize()
                .setPrizeId("P1")
                .setLotteryId("L1")
                .setPrizeLevel(1)
                .setPrizeName("一等奖")
                .setWinnerCount(winnerCount);
    }

    // ==================== 自动开奖 ====================

    @Test
    @DisplayName("autoDraw-到期未开奖的抽奖被自动开奖并通知中奖者")
    void autoDraw_dueLottery_drawsAndNotifies() {
        LotteryActivity activity = dueActivity();
        doReturn(List.of(activity)).when(service).list(any(Wrapper.class));
        doReturn(activity).when(service).getById("L1");
        when(mapper.update(isNull(), any(Wrapper.class))).thenReturn(1); // CAS 抢锁成功
        when(prizeMapper.selectList(any(Wrapper.class))).thenReturn(List.of(prize(1)));
        // 单名参与者（shuffle 后中奖者恒为 u1，便于断言通知接收方）
        when(participantMapper.selectList(any(Wrapper.class)))
                .thenReturn(List.of(participant("r1", "u1")));
        when(participantMapper.selectCount(any(Wrapper.class))).thenReturn(0L); // 核销码活动内不撞码
        when(participantMapper.update(isNull(), any(Wrapper.class))).thenReturn(1);

        int drawn = service.autoDrawDueLotteries();

        assertEquals(1, drawn);
        // 中奖标记批量更新 + 逐个中奖者核销码写入（1名中奖者 → 2次 participant update）
        verify(participantMapper, times(2)).update(isNull(), any(Wrapper.class));
        // 中奖通知（既有 remind 管线生产者）发送 1 条
        ArgumentCaptor<NotificationMessage> notice = ArgumentCaptor.forClass(NotificationMessage.class);
        verify(messageProducer, times(1)).sendNotification(notice.capture());
        assertEquals(NotificationMessage.NotificationType.SYSTEM, notice.getValue().getType());
        assertEquals("u1", notice.getValue().getToUserId());
        assertTrue(notice.getValue().getContent().matches(".*核销码 \\d{6}.*"),
                "通知内容应携带6位核销码");
    }

    @Test
    @DisplayName("autoDraw-无到期抽奖时空转返回0")
    void autoDraw_noDueLottery_returnsZero() {
        doReturn(Collections.emptyList()).when(service).list(any(Wrapper.class));

        assertEquals(0, service.autoDrawDueLotteries());
        verify(mapper, never()).update(isNull(), any(Wrapper.class));
        verify(messageProducer, never()).sendNotification(any(NotificationMessage.class));
    }

    @Test
    @DisplayName("autoDraw-参与人数不足按既有语义回退state并跳过，不影响开奖计数")
    void autoDraw_insufficientParticipants_skipsAndKeepsManualEntry() {
        LotteryActivity activity = dueActivity();
        activity.setMinParticipants(5); // 仅2人参与 → 不足
        doReturn(List.of(activity)).when(service).list(any(Wrapper.class));
        doReturn(activity).when(service).getById("L1");
        when(mapper.update(isNull(), any(Wrapper.class))).thenReturn(1); // CAS + 回退
        when(prizeMapper.selectList(any(Wrapper.class))).thenReturn(List.of(prize(1)));
        when(participantMapper.selectList(any(Wrapper.class)))
                .thenReturn(List.of(participant("r1", "u1"), participant("r2", "u2")));

        int drawn = service.autoDrawDueLotteries();

        assertEquals(0, drawn);
        // CAS 抢锁 + 人数不足回退 state=0（既有语义），共2次 activity update
        verify(mapper, times(2)).update(isNull(), any(Wrapper.class));
        // 不写中奖标记、不发通知
        verify(participantMapper, never()).update(isNull(), any(Wrapper.class));
        verify(messageProducer, never()).sendNotification(any(NotificationMessage.class));
    }

    @Test
    @DisplayName("autoDraw-已开奖的抽奖 CAS 抢锁失败幂等跳过，不重复开奖")
    void autoDraw_alreadyDrawn_casPreventsRedraw() {
        LotteryActivity activity = dueActivity();
        activity.setState(1); // 已被上一轮/创建者开奖
        doReturn(List.of(activity)).when(service).list(any(Wrapper.class));
        doReturn(activity).when(service).getById("L1");
        when(mapper.update(isNull(), any(Wrapper.class))).thenReturn(0); // CAS 抢锁失败

        int drawn = service.autoDrawDueLotteries();

        assertEquals(0, drawn);
        verify(prizeMapper, never()).selectList(any(Wrapper.class));
        verify(participantMapper, never()).update(isNull(), any(Wrapper.class));
        verify(messageProducer, never()).sendNotification(any(NotificationMessage.class));
    }

    @Test
    @DisplayName("autoDraw-系统性异常上抛使整批事务回滚（吞掉会让 CAS 半开奖状态被提交而卡死）")
    void autoDraw_systemicFailure_propagatesToRollBackBatch() {
        LotteryActivity bad = dueActivity();
        bad.setLotteryId("L_bad");
        LotteryActivity good = dueActivity();
        good.setLotteryId("L_good");
        doReturn(List.of(bad, good)).when(service).list(any(Wrapper.class));
        doReturn(bad).when(service).getById("L_bad");
        doReturn(good).when(service).getById("L_good");
        // 第一个抽奖 CAS 时抛系统性异常（死锁/连接中断等）
        when(mapper.update(isNull(), any(Wrapper.class)))
                .thenThrow(new RuntimeException("db deadlock"));

        // 系统性异常必须向上抛出 → 整批 @Transactional 回滚（v7-r1 V7-R1-3:
        // 逐项吞掉会让 CAS 已置 state=1 的半开奖状态照常提交，抽奖永久卡"已开奖"）
        RuntimeException ex = assertThrows(RuntimeException.class, () -> service.autoDrawDueLotteries());
        assertEquals("db deadlock", ex.getMessage());
        // 整批中止: 后续抽奖不继续，无中奖标记/通知写出
        verify(participantMapper, never()).update(isNull(), any(Wrapper.class));
        verify(messageProducer, never()).sendNotification(any(NotificationMessage.class));
    }

    @Test
    @DisplayName("autoDraw-核销码并发撞码（uk 唯一索引 DuplicateKey）换码重试后成功签发")
    void autoDraw_verifyCodeCollision_retriesWithNewCode() {
        LotteryActivity activity = dueActivity();
        doReturn(List.of(activity)).when(service).list(any(Wrapper.class));
        doReturn(activity).when(service).getById("L1");
        when(mapper.update(isNull(), any(Wrapper.class))).thenReturn(1); // CAS 抢锁成功
        when(prizeMapper.selectList(any(Wrapper.class))).thenReturn(List.of(prize(1)));
        when(participantMapper.selectList(any(Wrapper.class)))
                .thenReturn(List.of(participant("r1", "u1")));
        when(participantMapper.selectCount(any(Wrapper.class))).thenReturn(0L);
        // 第1次=中奖标记批量更新；第2次=核销码写入撞唯一索引；第3次=换码重试成功
        when(participantMapper.update(isNull(), any(Wrapper.class)))
                .thenReturn(1)
                .thenThrow(new org.springframework.dao.DuplicateKeyException("uk_lottery_participant_verify_code"))
                .thenReturn(1);

        int drawn = service.autoDrawDueLotteries();

        assertEquals(1, drawn);
        // 中奖标记 + 撞码 1 次 + 换码重试成功 = 3 次 participant update
        verify(participantMapper, times(3)).update(isNull(), any(Wrapper.class));
        ArgumentCaptor<NotificationMessage> notice = ArgumentCaptor.forClass(NotificationMessage.class);
        verify(messageProducer, times(1)).sendNotification(notice.capture());
        assertTrue(notice.getValue().getContent().matches(".*核销码 \\d{6}.*"),
                "换码重试后通知应携带最终签发的6位核销码");
    }

    @Test
    @DisplayName("autoDraw-核销码撞码重试耗尽（极端并发）上抛系统性异常，不假成功")
    void autoDraw_verifyCodeCollisionExhausted_propagates() {
        LotteryActivity activity = dueActivity();
        doReturn(List.of(activity)).when(service).list(any(Wrapper.class));
        doReturn(activity).when(service).getById("L1");
        when(mapper.update(isNull(), any(Wrapper.class))).thenReturn(1); // CAS 抢锁成功
        when(prizeMapper.selectList(any(Wrapper.class))).thenReturn(List.of(prize(1)));
        when(participantMapper.selectList(any(Wrapper.class)))
                .thenReturn(List.of(participant("r1", "u1")));
        when(participantMapper.selectCount(any(Wrapper.class))).thenReturn(0L);
        // 第1次=中奖标记；此后核销码写入持续撞码
        when(participantMapper.update(isNull(), any(Wrapper.class)))
                .thenReturn(1)
                .thenThrow(new org.springframework.dao.DuplicateKeyException("uk_lottery_participant_verify_code"));

        assertThrows(IllegalStateException.class, () -> service.autoDrawDueLotteries());
        verify(messageProducer, never()).sendNotification(any(NotificationMessage.class));
    }

    // ==================== 手动开奖（复用核心）核销码签发 ====================

    @Test
    @DisplayName("drawLottery-手动开奖复用核心: 中奖结果携带6位核销码")
    void manualDraw_winnersCarryVerifyCode() {
        LotteryActivity activity = dueActivity();
        doReturn(activity).when(service).getById("L1");
        when(mapper.update(isNull(), any(Wrapper.class))).thenReturn(1);
        when(prizeMapper.selectList(any(Wrapper.class))).thenReturn(List.of(prize(1)));
        when(participantMapper.selectList(any(Wrapper.class))).thenReturn(List.of(participant("r1", "u1")));
        when(participantMapper.selectCount(any(Wrapper.class))).thenReturn(0L);
        when(participantMapper.update(isNull(), any(Wrapper.class))).thenReturn(1);

        Map<String, Object> result = service.drawLottery("L1", "owner1");

        assertEquals(1, result.get("totalWinners"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> winners = (List<Map<String, Object>>) result.get("winners");
        assertEquals("u1", winners.get(0).get("userId"));
        assertTrue(winners.get(0).get("verifyCode").toString().matches("\\d{6}"),
                "开奖时应为每个中奖者签发6位核销码");
        assertEquals("r1", winners.get(0).get("recordId"));
    }

    @Test
    @DisplayName("drawLottery-非创建者无权开奖（自动开奖不经过该入口，权限语义不变）")
    void manualDraw_stranger_forbidden() {
        LotteryActivity activity = dueActivity();
        doReturn(activity).when(service).getById("L1");

        assertThrows(BusinessException.class, () -> service.drawLottery("L1", "stranger"));
        verify(mapper, never()).update(isNull(), any(Wrapper.class));
    }

    // ==================== 领奖核销 ====================

    private LotteryParticipant winnerRecord() {
        return new LotteryParticipant()
                .setId("r1")
                .setLotteryId("L1")
                .setUserId("u1")
                .setIsWinner(1)
                .setPrizeId("P1")
                .setPrizeClaimed(0)
                .setVerifyCode("123456");
    }

    @Test
    @DisplayName("verify-创建者按正确核销码核销成功并回写领取时间")
    void verify_byCreator_success() {
        doReturn(dueActivity()).when(service).getById("L1");
        when(participantMapper.selectById("r1")).thenReturn(winnerRecord());
        when(participantMapper.update(isNull(), any(Wrapper.class))).thenReturn(1); // CAS 成功

        Map<String, Object> result = service.verifyPrizeByCode("r1", " 123456 ", "owner1");

        assertEquals("u1", result.get("userId"));
        assertEquals(1, result.get("prizeClaimed"));
        assertNotNull(result.get("claimedTime"));
        verify(participantMapper, times(1)).update(isNull(), any(Wrapper.class));
    }

    @Test
    @DisplayName("verify-核销码不匹配时拒绝且不推进状态")
    void verify_wrongCode_rejected() {
        doReturn(dueActivity()).when(service).getById("L1");
        when(participantMapper.selectById("r1")).thenReturn(winnerRecord());

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.verifyPrizeByCode("r1", "654321", "owner1"));
        assertTrue(ex.getMessage().contains("不正确"));
        verify(participantMapper, never()).update(isNull(), any(Wrapper.class));
    }

    @Test
    @DisplayName("verify-核销码格式错误（非6位数字）拒绝")
    void verify_badFormat_rejected() {
        assertThrows(BusinessException.class,
                () -> service.verifyPrizeByCode("r1", "12ab56", "owner1"));
        verify(participantMapper, never()).selectById(anyString());
    }

    @Test
    @DisplayName("verify-CAS 失败(并发已核销)返回冲突，防重复核销")
    void verify_casLost_conflict() {
        doReturn(dueActivity()).when(service).getById("L1");
        when(participantMapper.selectById("r1")).thenReturn(winnerRecord());
        when(participantMapper.update(isNull(), any(Wrapper.class))).thenReturn(0); // 他人已核销

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.verifyPrizeByCode("r1", "123456", "owner1"));
        assertTrue(ex.getMessage().contains("已核销"));
    }

    @Test
    @DisplayName("verify-非中奖记录无法核销")
    void verify_notWinnerRecord_rejected() {
        LotteryParticipant notWinner = winnerRecord().setIsWinner(0);
        when(participantMapper.selectById("r1")).thenReturn(notWinner);

        assertThrows(BusinessException.class,
                () -> service.verifyPrizeByCode("r1", "123456", "owner1"));
        verify(mapper, never()).update(isNull(), any(Wrapper.class));
    }

    @Test
    @DisplayName("verify-陌生人（非创建者非管理员）无权核销")
    void verify_stranger_forbidden() {
        // 未开启 MockedStatic → SecurityUtils.isAdmin() 在单测上下文恒为 false
        doReturn(dueActivity()).when(service).getById("L1");
        when(participantMapper.selectById("r1")).thenReturn(winnerRecord());

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.verifyPrizeByCode("r1", "123456", "stranger"));
        assertTrue(ex.getMessage().contains("发奖方"));
        verify(participantMapper, never()).update(isNull(), any(Wrapper.class));
    }

    @Test
    @DisplayName("verify-管理员可跨创建者核销")
    void verify_admin_allowed() {
        securityMock = mockStatic(com.feige.common.security.SecurityUtils.class);
        securityMock.when(com.feige.common.security.SecurityUtils::isAdmin).thenReturn(true);
        doReturn(dueActivity()).when(service).getById("L1");
        when(participantMapper.selectById("r1")).thenReturn(winnerRecord());
        when(participantMapper.update(isNull(), any(Wrapper.class))).thenReturn(1);

        assertDoesNotThrow(() -> service.verifyPrizeByCode("r1", "123456", "platform-admin"));
    }

    @Test
    @DisplayName("verify-中奖记录不存在")
    void verify_recordNotFound() {
        when(participantMapper.selectById("missing")).thenReturn(null);

        assertThrows(BusinessException.class,
                () -> service.verifyPrizeByCode("missing", "123456", "owner1"));
    }

    // ==================== 我的中奖结果 ====================

    @Test
    @DisplayName("myResult-中奖者查看核销码；存量无码记录懒生成回写")
    void myResult_winner_backfillsVerifyCode() {
        doReturn(dueActivity()).when(service).getById("L1");
        LotteryParticipant legacyWinner = winnerRecord().setVerifyCode(null);
        when(participantMapper.selectOne(any(Wrapper.class))).thenReturn(legacyWinner);
        when(participantMapper.selectCount(any(Wrapper.class))).thenReturn(0L); // 码不撞
        when(participantMapper.update(isNull(), any(Wrapper.class))).thenReturn(1); // 回写成功
        when(prizeMapper.selectById("P1")).thenReturn(prize(1));

        Map<String, Object> result = service.getMyResult("L1", "u1", 1);

        assertEquals(Boolean.TRUE, result.get("participated"));
        assertEquals(Boolean.TRUE, result.get("isWinner"));
        assertEquals("一等奖", result.get("prizeName"));
        assertTrue(result.get("verifyCode").toString().matches("\\d{6}"));
        assertEquals(Boolean.FALSE, result.get("isCreator"));
    }

    @Test
    @DisplayName("myResult-未中奖用户不返回核销码与记录")
    void myResult_notWinner_noCode() {
        doReturn(dueActivity()).when(service).getById("L1");
        when(participantMapper.selectOne(any(Wrapper.class)))
                .thenReturn(participant("r9", "u9"));

        Map<String, Object> result = service.getMyResult("L1", "u9", 1);

        assertEquals(Boolean.TRUE, result.get("participated"));
        assertEquals(Boolean.FALSE, result.get("isWinner"));
        assertFalse(result.containsKey("verifyCode"));
    }

    @Test
    @DisplayName("myResult-创建者标记用于前端展示核销入口")
    void myResult_creatorFlag() {
        doReturn(dueActivity()).when(service).getById("L1");
        when(participantMapper.selectOne(any(Wrapper.class))).thenReturn(null);

        Map<String, Object> result = service.getMyResult("L1", "owner1", 1);

        assertEquals(Boolean.TRUE, result.get("isCreator"));
        assertEquals(Boolean.FALSE, result.get("participated"));
    }

    @Test
    @DisplayName("myResult-跨校访问拒绝")
    void myResult_crossSchool_forbidden() {
        doReturn(dueActivity()).when(service).getById("L1");

        assertThrows(BusinessException.class, () -> service.getMyResult("L1", "u1", 2));
    }

    // ==================== 中奖名单（创建者核销对账） ====================

    @Test
    @DisplayName("winners-创建者可查看中奖名单，名单不回传核销码")
    void winners_owner_canView_withoutCode() {
        doReturn(dueActivity()).when(service).getById("L1");
        when(participantMapper.selectList(any(Wrapper.class))).thenReturn(List.of(winnerRecord()));
        when(prizeMapper.selectList(any(Wrapper.class))).thenReturn(List.of(prize(1)));

        List<?> result = service.getWinners("L1", "owner1", 1);

        assertEquals(1, result.size());
        @SuppressWarnings("unchecked")
        Map<String, Object> item = (Map<String, Object>) result.get(0);
        assertEquals("r1", item.get("recordId"));
        assertEquals("一等奖", item.get("prizeName"));
        assertFalse(item.containsKey("verifyCode"), "核销码只能由中奖者本人出示，名单接口不回传");
    }

    @Test
    @DisplayName("winners-陌生人无权查看中奖名单")
    void winners_stranger_forbidden() {
        doReturn(dueActivity()).when(service).getById("L1");

        assertThrows(BusinessException.class, () -> service.getWinners("L1", "stranger", 1));
        verify(participantMapper, never()).selectList(any(Wrapper.class));
    }
}
