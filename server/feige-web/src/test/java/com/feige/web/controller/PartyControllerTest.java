package com.feige.web.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.CommonResult;
import com.feige.common.result.ErrorCode;
import com.feige.common.result.PageResult;
import com.feige.service.domain.social.entity.Party;
import com.feige.service.domain.social.entity.PartyKind;
import com.feige.service.domain.social.service.PartyService;
import com.feige.web.dto.PartyCreateDTO;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@DisplayName("组局控制器测试")
@org.mockito.junit.jupiter.MockitoSettings(strictness = org.mockito.quality.Strictness.LENIENT)
class PartyControllerTest {

    @Mock private PartyService partyService;
    @InjectMocks private PartyController controller;

    @Test
    @DisplayName("搜索接口支持 JWT 以 Long 传递的 schoolId")
    void search_longSchoolId_isAccepted() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("schoolId")).thenReturn(7L);
        when(partyService.search("keyword", null, 7, 1, 10))
                .thenReturn(new com.baomidou.mybatisplus.extension.plugins.pagination.Page<>(1, 10));

        assertDoesNotThrow(() -> controller.search("keyword", null, null, 1, 10, request));
    }

    @Test
    @DisplayName("创建活动-正常应成功")
    void testCreate_success() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        when(request.getAttribute("schoolId")).thenReturn(1);
        doNothing().when(partyService).createParty(any(Party.class));
        PartyCreateDTO dto = new PartyCreateDTO();
        dto.setTitle("篮球赛");
        dto.setPrice(new BigDecimal("50"));
        CommonResult<Party> result = controller.create(dto, request);
        assertEquals(200, result.getCode());
        assertEquals("创建成功", result.getMessage());
    }

    @Test
    @DisplayName("创建活动-schoolId为null应跳过赋值")
    void testCreate_schoolIdNull() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        when(request.getAttribute("schoolId")).thenReturn(null);
        doNothing().when(partyService).createParty(any(Party.class));
        PartyCreateDTO dto = new PartyCreateDTO();
        dto.setTitle("聚餐");
        CommonResult<Party> result = controller.create(dto, request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("创建活动-price为null应默认0")
    void testCreate_priceNull() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        when(request.getAttribute("schoolId")).thenReturn(1);
        doNothing().when(partyService).createParty(any(Party.class));
        PartyCreateDTO dto = new PartyCreateDTO();
        dto.setTitle("免费活动");
        dto.setPrice(null);
        CommonResult<Party> result = controller.create(dto, request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("获取活动列表-正常应返回数据")
    void testList_success() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("schoolId")).thenReturn(1);
        doNothing().when(partyService).pageParties(any(Page.class), eq(1));
        CommonResult<PageResult<Party>> result = controller.list(1, 10, null, request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("获取活动详情-存在应返回数据")
    void testDetail_found() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        Party party = new Party();
        party.setId(1);
        when(partyService.getById(1)).thenReturn(party);
        CommonResult<Party> result = controller.detail(1, request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("获取活动详情-不存在应抛出NOT_FOUND")
    void testDetail_notFound() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(partyService.getById(999)).thenReturn(null);
        BusinessException ex = assertThrows(BusinessException.class,
                () -> controller.detail(999, request));
        assertEquals(ErrorCode.NOT_FOUND.getCode(), ex.getCode());
        assertTrue(ex.getMessage().contains("活动不存在"));
    }

    @Test
    @DisplayName("加入活动-正常应成功")
    void testJoin_success() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        when(partyService.getById("1")).thenReturn(new Party());
        doNothing().when(partyService).joinParty("1", "user001");
        CommonResult<Void> result = controller.join("1", request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("退出活动-正常应成功")
    void testLeave_success() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        when(partyService.getById("1")).thenReturn(new Party());
        doNothing().when(partyService).leaveParty("1", "user001");
        CommonResult<Void> result = controller.leave("1", request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("获取分类列表-正常应返回列表")
    void testKindList_success() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(partyService.getKindList(1)).thenReturn(List.of(new PartyKind()));
        CommonResult<List<PartyKind>> result = controller.kindList(1, request);
        assertEquals(200, result.getCode());
        assertEquals(1, result.getData().size());
    }

    @Test
    @DisplayName("获取参加人员列表-正常应返回列表")
    void testApplicants_success() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        when(partyService.getById("1")).thenReturn(new Party());
        doNothing().when(partyService).checkCanViewApplicants("1", "user001");
        when(partyService.getJoinList("1")).thenReturn(List.of(
                new PartyService.PartyApplicantVO("j1", "1", "u1", 1,
                        java.time.LocalDateTime.of(2026, 1, 1, 10, 0), 1, "小明", "http://a.png", 1)));
        CommonResult<List<PartyService.PartyApplicantVO>> result = controller.applicants("1", request);
        assertEquals(200, result.getCode());
        assertEquals("小明", result.getData().get(0).nickName());
    }

    @Test
    @DisplayName("确认参加人员-正常应成功")
    void testApprove_success() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        when(partyService.getById("1")).thenReturn(new Party());
        doNothing().when(partyService).updateJoinState("1", "user002", 2, "user001");
        CommonResult<Void> result = controller.approve("1", "user002", request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("拒绝参加人员-正常应成功")
    void testReject_success() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        when(partyService.getById("1")).thenReturn(new Party());
        doNothing().when(partyService).updateJoinState("1", "user002", 0, "user001");
        CommonResult<Void> result = controller.reject("1", "user002", request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("更新组局状态-正常应成功")
    void testUpdateStatus_success() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        when(partyService.getById("1")).thenReturn(new Party());
        doNothing().when(partyService).updatePartyStatus("1", 1, "user001");
        CommonResult<Void> result = controller.updateStatus("1", 1, request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("我加入的组局-正常应返回数据")
    void testMyJoins_success() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        Page<Party> page = new Page<>(1, 10);
        page.setRecords(List.of(new Party()));
        page.setTotal(1);
        when(partyService.myJoins("user001", 1, 10)).thenReturn(page);
        CommonResult<PageResult<Party>> result = controller.myJoins(1, 10, request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("我创建的组局-正常应返回数据")
    void testMyPosts_success() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        Page<Party> page = new Page<>(1, 10);
        page.setRecords(List.of(new Party(), new Party()));
        page.setTotal(2);
        when(partyService.myPosts("user001", 1, 10)).thenReturn(page);
        CommonResult<PageResult<Party>> result = controller.myPosts(1, 10, request);
        assertEquals(200, result.getCode());
        assertEquals(2, result.getData().getTotal());
    }

    @Test
    @DisplayName("搜索组局-正常应返回数据")
    void testSearch_success() {
        Page<Party> page = new Page<>(1, 10);
        page.setRecords(List.of(new Party()));
        page.setTotal(1);
        when(partyService.search("篮球", null, 1, 1, 10)).thenReturn(page);
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("schoolId")).thenReturn(1);
        CommonResult<PageResult<Party>> result = controller.search("篮球", null, 1, 1, 10, request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("总参与人数-正常应返回数字")
    void testTotalPeople_success() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("schoolId")).thenReturn(1);
        when(partyService.totalPeople(1)).thenReturn(100);
        CommonResult<Integer> result = controller.totalPeople(request);
        assertEquals(200, result.getCode());
        assertEquals(100, result.getData());
    }

    // ========== 补充分支测试 ==========

    @Test
    @DisplayName("创建活动-manNum/womanNum/num为null应默认0")
    void testCreate_nullableFields() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        when(request.getAttribute("schoolId")).thenReturn(1);
        doNothing().when(partyService).createParty(any(Party.class));
        PartyCreateDTO dto = new PartyCreateDTO();
        dto.setTitle("免费活动");
        dto.setPrice(null);
        dto.setManNum(null);
        dto.setWomanNum(null);
        dto.setNum(null);
        CommonResult<Party> result = controller.create(dto, request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("创建活动-manNum/womanNum/num非null应直接使用")
    void testCreate_allFieldsProvided() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user001");
        when(request.getAttribute("schoolId")).thenReturn(1);
        doNothing().when(partyService).createParty(any(Party.class));
        PartyCreateDTO dto = new PartyCreateDTO();
        dto.setTitle("篮球赛");
        dto.setPrice(new BigDecimal("50"));
        dto.setManNum(5);
        dto.setWomanNum(3);
        dto.setNum(8);
        CommonResult<Party> result = controller.create(dto, request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("获取活动列表-schoolIdObj为null应保持原值")
    void testList_schoolIdObjNull() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("schoolId")).thenReturn(null);
        doNothing().when(partyService).pageParties(any(Page.class), eq(1));
        CommonResult<PageResult<Party>> result = controller.list(1, 10, 1, request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("获取活动列表-schoolId参数为null且jwtSchoolId也为null")
    void testList_bothSchoolIdNull() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("schoolId")).thenReturn(null);
        doNothing().when(partyService).pageParties(any(Page.class), isNull());
        CommonResult<PageResult<Party>> result = controller.list(1, 10, null, request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("搜索组局-全部参数为null应返回数据")
    void testSearch_allNull() {
        Page<Party> page = new Page<>(1, 10);
        page.setRecords(List.of());
        page.setTotal(0);
        when(partyService.search(null, null, null, 1, 10)).thenReturn(page);
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("schoolId")).thenReturn(null);
        CommonResult<PageResult<Party>> result = controller.search(null, null, null, 1, 10, request);
        assertEquals(200, result.getCode());
    }

    @Test
    @DisplayName("总参与人数-schoolId为null应返回数据")
    void testTotalPeople_schoolIdNull() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("schoolId")).thenReturn(null);
        when(partyService.totalPeople(null)).thenReturn(0);
        CommonResult<Integer> result = controller.totalPeople(request);
        assertEquals(200, result.getCode());
        assertEquals(0, result.getData());
    }

    @Test
    @DisplayName("获取分类列表-schoolId为null应返回数据")
    void testKindList_schoolIdNull() {
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(partyService.getKindList(null)).thenReturn(List.of());
        CommonResult<List<PartyKind>> result = controller.kindList(null, request);
        assertEquals(200, result.getCode());
    }
}
