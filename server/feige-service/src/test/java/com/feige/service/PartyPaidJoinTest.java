package com.feige.service;

import com.feige.common.exception.BusinessException;import com.feige.service.domain.social.entity.Party;
import com.feige.service.domain.social.entity.PartyJoin;
import com.feige.service.domain.social.mapper.PartyJoinMapper;
import com.feige.service.domain.social.mapper.PartyKindMapper;
import com.feige.service.domain.social.mapper.PartyMapper;
import com.feige.service.domain.social.service.impl.PartyServiceImpl;
import com.feige.service.domain.payment.service.PayRecordService;
import com.feige.service.domain.user.service.UserService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.redis.core.SetOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 功能A(组局付费真代收): joinParty 付费校验测试。
 * price>0 的组局必须存在 PAID 支付记录（PayRecord orderType=PARTY, relatedId=partyId），
 * 对齐 SignUpServiceImpl.hasPaidRecord 模式；payRecordService 缺失时 fail-closed。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class PartyPaidJoinTest extends MybatisPlusTestBase {
    @Mock PartyMapper mapper;
    @Mock PartyJoinMapper joinMapper;
    @Mock PartyKindMapper kindMapper;
    @Mock StringRedisTemplate redis;
    @Mock SetOperations<String, String> sets;
    @Mock UserService users;
    @Mock PayRecordService payRecordService;
    private PartyServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new PartyServiceImpl(redis, kindMapper, joinMapper, users);
        ReflectionTestUtils.setField(service, "baseMapper", mapper);
        ReflectionTestUtils.setField(service, "payRecordService", payRecordService);
        lenient().when(redis.opsForSet()).thenReturn(sets);
        lenient().when(mapper.selectPage(any(), any())).thenAnswer(inv -> inv.getArgument(0));
        lenient().when(joinMapper.selectPage(any(), any())).thenAnswer(inv -> inv.getArgument(0));
        TransactionSynchronizationManager.initSynchronization();
    }

    @AfterEach
    void tearDown() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    private Party paidParty() {
        // V5-R1-6: 在线收费组局 = price>0 且 payType 为在线收费（新发布页写入值）
        return new Party().setId(1).setTitle("收费组局").setUserId("owner")
                .setStatus(1).setNum(5).setNumJoin(0)
                .setPrice(new BigDecimal("20.00"))
                .setPayType("在线收费");
    }

    @Test
    void paidPartyRejectsJoinWithoutPaidRecord() {
        Party party = paidParty();
        when(mapper.selectById("1")).thenReturn(party);
        when(payRecordService.hasPaidRecord("u", "PARTY", "1")).thenReturn(false);

        BusinessException ex = assertThrows(BusinessException.class, () -> service.joinParty("1", "u"));
        assertTrue(ex.getMessage().contains("付费"));
        // 未支付拒绝: 不得写入报名记录、不得占名额
        verify(joinMapper, org.mockito.Mockito.never()).insert(any(PartyJoin.class));
        verify(mapper, org.mockito.Mockito.never()).update(isNull(), any());
    }

    @Test
    void paidPartyAllowsJoinWithPaidRecordAndOccupiesQuota() {
        Party party = paidParty();
        when(mapper.selectById("1")).thenReturn(party);
        when(payRecordService.hasPaidRecord("u", "PARTY", "1")).thenReturn(true);
        when(joinMapper.selectOne(any())).thenReturn(null);
        when(joinMapper.insert(any(PartyJoin.class))).thenReturn(1);
        when(mapper.update(isNull(), any())).thenReturn(1);

        service.joinParty("1", "u");
        for (TransactionSynchronization sync : TransactionSynchronizationManager.getSynchronizations()) {
            sync.afterCommit();
        }
        verify(joinMapper).insert(argThat((PartyJoin j) ->
                "1".equals(j.getPartyId()) && "u".equals(j.getUserId())));
        // CAS 占名额
        verify(mapper).update(isNull(), any());
        verify(sets).add("feige:party:join:1", "u");
    }

    @Test
    void freePartySkipsPaidCheckEntirely() {
        Party free = new Party().setId(1).setStatus(1).setNum(5).setNumJoin(0)
                .setPrice(BigDecimal.ZERO);
        when(mapper.selectById("1")).thenReturn(free);
        when(joinMapper.selectOne(any())).thenReturn(null);
        when(joinMapper.insert(any(PartyJoin.class))).thenReturn(1);
        when(mapper.update(isNull(), any())).thenReturn(1);

        // 免费组局: 即使 payRecordService 返回 false 也可加入（不查支付记录语义由 never 校验体现）
        service.joinParty("1", "u");
        verify(joinMapper).insert(any(PartyJoin.class));
        verify(payRecordService, org.mockito.Mockito.never())
                .hasPaidRecord(eq("u"), eq("PARTY"), eq("1"));
    }

    @Test
    void paidPartyFailsClosedWhenPayRecordServiceMissing() {
        Party party = paidParty();
        when(mapper.selectById("1")).thenReturn(party);
        ReflectionTestUtils.setField(service, "payRecordService", null);

        // fail-closed: 校验门面缺失时拒绝，防止付费校验被绕过
        assertThrows(BusinessException.class, () -> service.joinParty("1", "u"));
    }

    @Test
    void paidPartyJoinLosesRaceWhenCapacityCasMisses() {
        Party party = paidParty().setNum(2).setNumJoin(1);
        when(mapper.selectById("1")).thenReturn(party);
        when(payRecordService.hasPaidRecord("u", "PARTY", "1")).thenReturn(true);
        when(joinMapper.selectOne(any())).thenReturn(null);
        when(joinMapper.insert(any(PartyJoin.class))).thenReturn(1);
        // 并发: 名额 CAS (num_join < num) 未命中 → 人数已满，事务回滚
        when(mapper.update(isNull(), any())).thenReturn(0);

        BusinessException ex = assertThrows(BusinessException.class, () -> service.joinParty("1", "u"));
        assertTrue(ex.getMessage().contains("人数已满"));
    }

    @Test
    void legacyPartyWithoutPriceRemainsFree() {
        // 存量组局 price 为 NULL: 走免费逻辑，不受付费校验影响
        Party legacy = new Party().setId(1).setStatus(1).setNum(5).setNumJoin(0);
        when(mapper.selectById("1")).thenReturn(legacy);
        when(joinMapper.selectOne(any())).thenReturn(null);
        when(joinMapper.insert(any(PartyJoin.class))).thenReturn(1);
        when(mapper.update(isNull(), any())).thenReturn(1);

        service.joinParty("1", "u");
        verify(payRecordService, org.mockito.Mockito.never())
                .hasPaidRecord(any(), any(), any());
    }

    @Test
    void legacyPricePositiveWithOldAaTextIsNotBlocked() {
        // V5-R1-6修复(P2): 存量 price>0 旧数据（旧文案"AA制"/"到店AA"等）price 原语义为
        // 展示性"每人费用"，按线下结算处理 — join 不强制在线支付、不校验支付记录
        Party legacyAA = new Party().setId(1).setStatus(1).setNum(5).setNumJoin(0)
                .setPrice(new BigDecimal("50.00")).setPayType("AA制");
        when(mapper.selectById("1")).thenReturn(legacyAA);
        when(joinMapper.selectOne(any())).thenReturn(null);
        when(joinMapper.insert(any(PartyJoin.class))).thenReturn(1);
        when(mapper.update(isNull(), any())).thenReturn(1);

        service.joinParty("1", "u");
        verify(joinMapper).insert(any(PartyJoin.class));
        verify(payRecordService, org.mockito.Mockito.never())
                .hasPaidRecord(any(), any(), any());
    }

    @Test
    void legacyPricePositiveWithArrivalAaTextIsNotBlocked() {
        // 同上: 新文案"到店AA"（线下结算语义）即使 price>0 也不拦截
        Party arrivalAA = new Party().setId(1).setStatus(1).setNum(5).setNumJoin(0)
                .setPrice(new BigDecimal("30.00")).setPayType("到店AA");
        when(mapper.selectById("1")).thenReturn(arrivalAA);
        when(joinMapper.selectOne(any())).thenReturn(null);
        when(joinMapper.insert(any(PartyJoin.class))).thenReturn(1);
        when(mapper.update(isNull(), any())).thenReturn(1);

        service.joinParty("1", "u");
        verify(payRecordService, org.mockito.Mockito.never())
                .hasPaidRecord(any(), any(), any());
    }

    @Test
    void onlineEnumPayTypeWithPriceIsBlocked() {
        // 'ONLINE' 枚举值（后端兼容口径）同样视为在线收费 — 无支付记录仍拒绝
        Party online = new Party().setId(1).setStatus(1).setNum(5).setNumJoin(0)
                .setPrice(new BigDecimal("20.00")).setPayType("ONLINE");
        when(mapper.selectById("1")).thenReturn(online);
        when(payRecordService.hasPaidRecord("u", "PARTY", "1")).thenReturn(false);

        BusinessException ex = assertThrows(BusinessException.class, () -> service.joinParty("1", "u"));
        assertTrue(ex.getMessage().contains("付费"));
    }
}
