package com.feige.web.controller;

import com.feige.common.result.CommonResult;
import com.feige.common.security.SecurityUtils;
import com.feige.service.domain.user.entity.Badge;
import com.feige.service.domain.user.service.BadgeService;
import com.feige.service.domain.user.service.UserLevelService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class UserLevelControllerCoverageTest {

    @Mock private UserLevelService userLevelService;
    @Mock private BadgeService badgeService;
    @InjectMocks private UserLevelController controller;

    @Test
    void getMyLevelInfo_usesCurrentUser() {
        Map<String, Object> info = Map.of("level", 4, "title", "活跃用户");
        when(userLevelService.getUserLevelInfo("u-1")).thenReturn(info);
        try (MockedStatic<SecurityUtils> security = mockStatic(SecurityUtils.class)) {
            security.when(SecurityUtils::getCurrentUserId).thenReturn("u-1");
            CommonResult<Map<String, Object>> result = controller.getMyLevelInfo();
            assertEquals(info, result.getData());
            verify(userLevelService).getUserLevelInfo("u-1");
        }
    }

    @Test
    void getUserLevelInfo_delegatesRequestedUser() {
        Map<String, Object> info = Map.of("level", 2);
        when(userLevelService.getUserLevelInfo("u-2")).thenReturn(info);
        assertEquals(info, controller.getUserLevelInfo("u-2").getData());
    }

    @Test
    void getLevelConfigs_returnsConfiguredRows() {
        List<Map<String, Object>> configs = List.of(Map.of("level", 1, "requiredGrowth", 0));
        when(userLevelService.getLevelConfigs()).thenReturn(configs);
        assertEquals(configs, controller.getLevelConfigs().getData());
    }

    @Test
    void getMyBadges_usesCurrentUser() {
        Map<String, Object> detail = Map.of("earned", 3);
        when(badgeService.getUserBadgeDetail("u-1")).thenReturn(detail);
        try (MockedStatic<SecurityUtils> security = mockStatic(SecurityUtils.class)) {
            security.when(SecurityUtils::getCurrentUserId).thenReturn("u-1");
            assertEquals(detail, controller.getMyBadges().getData());
        }
    }

    @Test
    void getUserBadges_delegatesRequestedUser() {
        Map<String, Object> detail = Map.of("earned", 1);
        when(badgeService.getUserBadgeDetail("u-2")).thenReturn(detail);
        assertEquals(detail, controller.getUserBadges("u-2").getData());
    }

    @Test
    void getAllBadges_mapsAllPublicBadgeFields() {
        Badge badge = new Badge()
                .setId("b-1")
                .setName("早起鸟")
                .setDescription("连续签到")
                .setIconUrl("/badge.png")
                .setCategory("signin")
                .setConditionType("days")
                .setConditionValue(7);
        when(badgeService.getEnabledBadges()).thenReturn(List.of(badge));

        CommonResult<List<Map<String, Object>>> result = controller.getAllBadges();

        assertEquals(200, result.getCode());
        assertEquals(1, result.getData().size());
        Map<String, Object> mapped = result.getData().get(0);
        assertEquals("b-1", mapped.get("id"));
        assertEquals("早起鸟", mapped.get("name"));
        assertEquals("连续签到", mapped.get("description"));
        assertEquals("/badge.png", mapped.get("iconUrl"));
        assertEquals("signin", mapped.get("category"));
        assertEquals("days", mapped.get("conditionType"));
        assertEquals(7, mapped.get("conditionValue"));
    }

    @Test
    void getAllBadges_emptyServiceResult_returnsEmptyList() {
        when(badgeService.getEnabledBadges()).thenReturn(List.of());
        assertTrue(controller.getAllBadges().getData().isEmpty());
    }
}
