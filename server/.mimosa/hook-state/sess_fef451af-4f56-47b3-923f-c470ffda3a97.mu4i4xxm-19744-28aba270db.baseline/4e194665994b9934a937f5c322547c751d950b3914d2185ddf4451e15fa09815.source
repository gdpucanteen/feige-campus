package com.feige.web.controller;

import com.feige.common.result.CommonResult;
import com.feige.common.result.PageResult;
import com.feige.service.domain.social.entity.Party;
import com.feige.service.domain.social.entity.PartyKind;
import com.feige.service.domain.social.service.PartyService;
import com.feige.web.dto.PartyCreateDTO;
import com.feige.web.security.RateLimit;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import com.feige.web.util.RequestAttributes;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * 组局控制器 — 迁移自原始 PartyController
 * 原始路径: /party/* → 新路径: /v1/party/*
 */
@Slf4j
@RestController
@RequestMapping("/v1/party")
@RequiredArgsConstructor
@Tag(name = "组局管理", description = "活动发布/列表/详情/加入/退出/管理/搜索")
public class PartyController {

    private final PartyService partyService;

    @Operation(summary = "创建活动")
    @PostMapping("/create")
    @RateLimit(key = "user", limit = 10, window = 60, name = "party-create")
    public CommonResult<Party> create(@Valid @RequestBody PartyCreateDTO dto, HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        // S5修复: 使用DTO防止Mass Assignment，敏感字段服务端赋值
        Party party = new Party();
        party.setTitle(dto.getTitle());
        party.setKindId(dto.getKindId());
        party.setDetail(dto.getDetail());
        party.setTime(dto.getTime());
        party.setAddress(dto.getAddress());
        party.setLat(dto.getLat());
        party.setLng(dto.getLng());
        party.setSexId(dto.getSexId());
        party.setSexType(dto.getSexType());
        // T3.4修复: price 改为可空，默认 0（免费组局为主）
        party.setPrice(dto.getPrice() != null ? dto.getPrice() : java.math.BigDecimal.ZERO);
        party.setPayType(dto.getPayType());
        party.setImages(dto.getImages());
        party.setManNum(dto.getManNum() != null ? dto.getManNum() : 0);
        party.setWomanNum(dto.getWomanNum() != null ? dto.getWomanNum() : 0);
        party.setNum(dto.getNum() != null ? dto.getNum() : 0);
        // 服务端强制赋值，客户端不可控
        party.setUserId(userId);
        party.setIsOfficial(0);
        party.setNumJoin(0);
        party.setStatus(0);
        // C1修复: schoolId 从JWT令牌获取并强制覆盖，防止跨校创建
        Object schoolIdObj = request.getAttribute("schoolId");
        if (schoolIdObj != null) {
            Integer currentSchoolId = RequestAttributes.schoolIdInt(schoolIdObj);
            if (currentSchoolId != null) party.setSchoolId(currentSchoolId);
        }
        partyService.createParty(party);
        return CommonResult.ok(party, "创建成功");
    }

    @Operation(summary = "获取活动列表")
    @GetMapping("/list")
    public CommonResult<PageResult<Party>> list(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int pageSize,
            @RequestParam(required = false) Integer schoolId,
            HttpServletRequest request
    ) {
        // BUG-005: schoolId 从 JWT 获取，防止跨校访问
        Object schoolIdObj = request.getAttribute("schoolId");
        if (schoolIdObj != null) {
            schoolId = RequestAttributes.schoolIdInt(schoolIdObj);
        }
        var p = new com.baomidou.mybatisplus.extension.plugins.pagination.Page<Party>(page, pageSize);
        partyService.pageParties(p, schoolId);
        return CommonResult.ok(PageResult.from(p));
    }

    @Operation(summary = "获取活动详情")
    @GetMapping("/{id}")
    public CommonResult<Party> detail(@PathVariable Integer id, HttpServletRequest request) {
        // 修复Bug#30: getById可能返回null，应抛出404而非返回ok(null)
        Party party = partyService.getById(id);
        if (party == null) {
            throw new com.feige.common.exception.BusinessException(
                    com.feige.common.result.ErrorCode.NOT_FOUND, "活动不存在");
        }
        ensureSameSchool(party, request);
        return CommonResult.ok(party);
    }

    @Operation(summary = "加入活动")
    @PostMapping("/{id}/join")
    @RateLimit(key = "user", limit = 10, window = 60, name = "party-join")
    public CommonResult<Void> join(@PathVariable String id, HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        ensureSameSchool(partyService.getById(id), request);
        partyService.joinParty(id, userId);
        return CommonResult.ok();
    }

    @Operation(summary = "退出活动")
    @PostMapping("/{id}/leave")
    @RateLimit(key = "user", limit = 10, window = 60, name = "party-leave")
    public CommonResult<Void> leave(@PathVariable String id, HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        ensureSameSchool(partyService.getById(id), request);
        partyService.leaveParty(id, userId);
        return CommonResult.ok();
    }

    // P0-4: 轻量端点 — 详情页据此显隐"加入/退出"按钮（applicants 仅创建者可见，不适用于普通用户）
    @Operation(summary = "查询当前用户是否已加入组局")
    @GetMapping("/{id}/joined")
    public CommonResult<Boolean> joined(@PathVariable String id, HttpServletRequest request) {
        String userId = (String) request.getAttribute("userId");
        ensureSameSchool(partyService.getById(id), request);
        return CommonResult.ok(partyService.hasJoined(id, userId));
    }

    // ============ 以下为新增端点 ============

    @Operation(summary = "获取组局分类列表")
    @GetMapping("/kind-list")
    public CommonResult<List<PartyKind>> kindList(@RequestParam(required = false) Integer schoolId,
                                                   HttpServletRequest request) {
        Object jwtSchoolId = request.getAttribute("schoolId");
        if (jwtSchoolId instanceof Number currentSchoolId) {
            schoolId = currentSchoolId.intValue();
        }
        return CommonResult.ok(partyService.getKindList(schoolId));
    }

    @Operation(summary = "获取活动参加人员列表")
    @GetMapping("/{id}/applicants")
    public CommonResult<List<PartyService.PartyApplicantVO>> applicants(@PathVariable String id,
            HttpServletRequest request) {
        // SEC-PARTY-CTL-02修复: 校验当前用户是否有权查看（活动创建者或管理员）
        String currentUserId = (String) request.getAttribute("userId");
        ensureSameSchool(partyService.getById(id), request);
        partyService.checkCanViewApplicants(id, currentUserId);
        // PM-social P1-6(BUG-17): 服务层联 user 表返回昵称/头像（注销/封禁降级显示）
        return CommonResult.ok(partyService.getJoinList(id));
    }

    @Operation(summary = "确认参加人员")
    @PostMapping("/{id}/approve/{userId}")
    @RateLimit(key = "user", limit = 10, window = 60, name = "party-approve")
    public CommonResult<Void> approve(@PathVariable String id, @PathVariable String userId,
                                      HttpServletRequest request) {
        String currentUserId = (String) request.getAttribute("userId");
        ensureSameSchool(partyService.getById(id), request);
        partyService.updateJoinState(id, userId, 2, currentUserId);
        return CommonResult.ok();
    }

    @Operation(summary = "拒绝/踢出参加人员")
    @PostMapping("/{id}/reject/{userId}")
    @RateLimit(key = "user", limit = 10, window = 60, name = "party-reject")
    public CommonResult<Void> reject(@PathVariable String id, @PathVariable String userId,
                                     HttpServletRequest request) {
        String currentUserId = (String) request.getAttribute("userId");
        ensureSameSchool(partyService.getById(id), request);
        partyService.updateJoinState(id, userId, 0, currentUserId);
        return CommonResult.ok();
    }

    @Operation(summary = "更新组局状态")
    @PutMapping("/{id}/status")
    public CommonResult<Void> updateStatus(@PathVariable String id, @RequestParam int status,
                                            HttpServletRequest request) {
        String currentUserId = (String) request.getAttribute("userId");
        ensureSameSchool(partyService.getById(id), request);
        partyService.updatePartyStatus(id, status, currentUserId);
        return CommonResult.ok();
    }

    @Operation(summary = "我加入的组局")
    @GetMapping("/my-joins")
    public CommonResult<PageResult<Party>> myJoins(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int pageSize,
            HttpServletRequest request
    ) {
        String userId = (String) request.getAttribute("userId");
        var result = partyService.myJoins(userId, page, pageSize);
        return CommonResult.ok(PageResult.from(result));
    }

    @Operation(summary = "我创建的组局")
    @GetMapping("/my-posts")
    public CommonResult<PageResult<Party>> myPosts(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int pageSize,
            HttpServletRequest request
    ) {
        String userId = (String) request.getAttribute("userId");
        var result = partyService.myPosts(userId, page, pageSize);
        return CommonResult.ok(PageResult.from(result));
    }

    @Operation(summary = "搜索组局")
    @GetMapping("/search")
    public CommonResult<PageResult<Party>> search(
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) Integer kindId,
            @RequestParam(required = false) Integer schoolId,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int pageSize,
            HttpServletRequest request
    ) {
        // SEC-PARTY-CTL-01修复: schoolId 从 JWT 获取，防止跨校搜索
        Object jwtSchoolId = request.getAttribute("schoolId");
        Integer effectiveSchoolId = jwtSchoolId instanceof Number
                ? RequestAttributes.schoolIdInt(jwtSchoolId) : schoolId;
        var result = partyService.search(keyword, kindId, effectiveSchoolId, page, pageSize);
        return CommonResult.ok(PageResult.from(result));
    }

    @Operation(summary = "总参与人数")
    @GetMapping("/total-people")
    // SEC-PARTY-CTL-03修复: schoolId 从 JWT 获取，不接收客户端传参，与 schoolId-from-JWT 策略一致
    public CommonResult<Integer> totalPeople(HttpServletRequest request) {
        Object jwtSchoolId = request.getAttribute("schoolId");
        Integer schoolId = RequestAttributes.schoolIdInt(jwtSchoolId);
        return CommonResult.ok(partyService.totalPeople(schoolId));
    }

    private void ensureSameSchool(Party party, HttpServletRequest request) {
        if (party == null) {
            // DIM-B2修复: 原 GBK/UTF-8 mojibake 文案恢复为正确中文
            throw new com.feige.common.exception.BusinessException(
                    com.feige.common.result.ErrorCode.NOT_FOUND, "活动不存在");
        }
        Object schoolId = request.getAttribute("schoolId");
        if (schoolId instanceof Number current && party.getSchoolId() != null
                && party.getSchoolId().intValue() != current.intValue()) {
            // DIM-B2修复: 原 GBK/UTF-8 mojibake 文案恢复为正确中文
            throw new com.feige.common.exception.BusinessException(
                    com.feige.common.result.ErrorCode.FORBIDDEN, "无权访问其他学校的组局");
        }
    }
}
