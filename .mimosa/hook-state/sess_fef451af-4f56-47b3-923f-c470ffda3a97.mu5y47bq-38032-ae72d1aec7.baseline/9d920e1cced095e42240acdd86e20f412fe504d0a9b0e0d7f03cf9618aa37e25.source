package com.feige.web.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.CommonResult;
import com.feige.common.result.PageResult;
import com.feige.web.dto.PartyCreateDTO;
import com.feige.service.domain.social.entity.Party;
import com.feige.service.domain.social.entity.PartyKind;
import com.feige.service.domain.social.service.PartyService;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * PartyController：创建/列表/详情/加入/退出/管理/搜索 + ensureSameSchool 全分支
 */
class PartyControllerCoverage2Test {

    @Mock private PartyService partyService;
    @Mock private HttpServletRequest request;

    private PartyController controller;
    private Party party;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        controller = new PartyController(partyService);
        when(request.getAttribute("userId")).thenReturn("u1");
        when(request.getAttribute("schoolId")).thenReturn(1);
        party = new Party();
        party.setId(5);
        party.setSchoolId(1);
        doReturn(party).when(partyService).getById(any());
    }

    @Test
    void create() {
        PartyCreateDTO dto = new PartyCreateDTO();
        dto.setTitle("t");
        dto.setKindId(1);
        dto.setDetail("d");
        dto.setTime(java.time.LocalDateTime.of(2026, 9, 7, 10, 0));
        dto.setAddress("a");
        dto.setLat("1.0");
        dto.setLng("2.0");
        dto.setSexId(0);
        dto.setSexType("0");
        dto.setPayType("0");
        dto.setImages("img");
        // price/manNum/womanNum/num 默认值分支
        Party created = controller.create(dto, request).getData();
        assertEquals(BigDecimal.ZERO, created.getPrice());
        assertEquals(0, created.getManNum());
        assertEquals(0, created.getWomanNum());
        assertEquals(0, created.getNum());
        assertEquals("u1", created.getUserId());
        assertEquals(1, created.getSchoolId());
        verify(partyService).createParty(any());

        // 带值 + schoolId 为 null
        when(request.getAttribute("schoolId")).thenReturn(null);
        dto.setPrice(new BigDecimal("9.9"));
        dto.setManNum(2);
        dto.setWomanNum(3);
        dto.setNum(5);
        Party created2 = controller.create(dto, request).getData();
        assertEquals(new BigDecimal("9.9"), created2.getPrice());
        assertEquals(2, created2.getManNum());
    }

    @Test
    void list_andDetail() {
        when(request.getAttribute("schoolId")).thenReturn(3);
        Page<Party> p = new Page<>(1, 10, 2);
        p.setRecords(List.of(party));
        doAnswer(inv -> {
            Page<Party> arg = inv.getArgument(0);
            arg.setRecords(List.of(party));
            arg.setTotal(2);
            return null;
        }).when(partyService).pageParties(any(Page.class), eq(3));
        CommonResult<PageResult<Party>> r = controller.list(1, 10, 99, request);
        assertEquals(2, r.getData().getTotal());

        when(request.getAttribute("schoolId")).thenReturn(1);
        assertSame(party, controller.detail(5, request).getData());
        // getById null → 404
        doReturn(null).when(partyService).getById(any());
        assertThrows(BusinessException.class, () -> controller.detail(5, request));
        // schoolId 不匹配 → FORBIDDEN
        party.setSchoolId(9);
        doReturn(party).when(partyService).getById(any());
        when(request.getAttribute("schoolId")).thenReturn(1);
        assertThrows(BusinessException.class, () -> controller.detail(5, request));
        party.setSchoolId(null); // schoolId null → 通过
        controller.detail(5, request);
    }

    @Test
    void join_leave_approve_reject_status() {
        controller.join("5", request);
        verify(partyService).joinParty("5", "u1");
        controller.leave("5", request);
        verify(partyService).leaveParty("5", "u1");
        controller.approve("5", "u8", request);
        verify(partyService).updateJoinState("5", "u8", 2, "u1");
        controller.reject("5", "u8", request);
        verify(partyService).updateJoinState("5", "u8", 0, "u1");
        controller.updateStatus("5", 1, request);
        verify(partyService).updatePartyStatus("5", 1, "u1");
        // ensureSameSchool null party → NOT_FOUND
        doReturn(null).when(partyService).getById(any());
        assertThrows(BusinessException.class, () -> controller.join("5", request));
        // Number 不匹配
        party.setSchoolId(2);
        doReturn(party).when(partyService).getById(any());
        assertThrows(BusinessException.class, () -> controller.leave("5", request));
    }

    @Test
    void kindList_applicants() {
        when(request.getAttribute("schoolId")).thenReturn(2);
        when(partyService.getKindList(2)).thenReturn(List.of(new PartyKind()));
        assertEquals(1, controller.kindList(null, request).getData().size());
        when(request.getAttribute("schoolId")).thenReturn(null);
        when(partyService.getKindList(7)).thenReturn(List.of());
        assertEquals(0, controller.kindList(7, request).getData().size());

        when(request.getAttribute("schoolId")).thenReturn(1);
        when(partyService.getJoinList("5")).thenReturn(List.of(
                new PartyService.PartyApplicantVO("j1", "5", "u8", 1, null, 1, "昵称", null, 1)));
        assertEquals(1, controller.applicants("5", request).getData().size());
        verify(partyService).checkCanViewApplicants("5", "u1");
    }

    @Test
    void myJoins_myPosts_search_totalPeople() {
        Page<Party> p = new Page<>(1, 10, 1);
        p.setRecords(List.of(party));
        when(partyService.myJoins("u1", 1, 10)).thenReturn(p);
        assertEquals(1, controller.myJoins(1, 10, request).getData().getList().size());
        when(partyService.myPosts("u1", 1, 10)).thenReturn(p);
        assertEquals(1, controller.myPosts(1, 10, request).getData().getList().size());

        when(request.getAttribute("schoolId")).thenReturn(4);
        when(partyService.search("kw", 3, 4, 1, 10)).thenReturn(p);
        controller.search("kw", 3, 99, 1, 10, request);
        verify(partyService).search("kw", 3, 4, 1, 10);
        when(request.getAttribute("schoolId")).thenReturn(null);
        when(partyService.search("kw", 3, 8, 1, 10)).thenReturn(p);
        controller.search("kw", 3, 8, 1, 10, request);

        when(request.getAttribute("schoolId")).thenReturn(4);
        when(partyService.totalPeople(4)).thenReturn(12);
        assertEquals(12, controller.totalPeople(request).getData());
    }
}
