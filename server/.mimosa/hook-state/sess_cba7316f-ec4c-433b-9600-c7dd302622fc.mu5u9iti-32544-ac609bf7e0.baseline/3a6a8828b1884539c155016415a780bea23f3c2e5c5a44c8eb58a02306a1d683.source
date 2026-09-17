package com.feige.service;

import com.feige.service.domain.content.entity.Content;
import com.feige.service.domain.content.entity.Plate;
import com.feige.service.domain.content.mapper.PlateModeratorMapper;
import com.feige.service.domain.content.mapper.PlateMapper;
import com.feige.service.domain.content.service.PlateModeratorService;
import com.feige.service.domain.user.entity.User;
import com.feige.service.domain.user.service.UserService;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PlateModeratorServiceTest {

    private final PlateMapper plateMapper = mock(PlateMapper.class);
    private final UserService userService = mock(UserService.class);
    // P2-16b: 任命版主 Mapper 不注入（null）→ 降级为仅创建者判定，与旧行为一致
    private final PlateModeratorService service = new PlateModeratorService(plateMapper, userService);

    @Test
    void moderatorAccessRequiresMatchingPlateOwner() {
        assertFalse(service.isModerator(null, "plate-1"));
        assertFalse(service.isModerator("user-1", null));
        verify(plateMapper, never()).selectById(org.mockito.ArgumentMatchers.any());

        when(plateMapper.selectById("missing")).thenReturn(null);
        assertFalse(service.isModerator("user-1", "missing"));

        when(plateMapper.selectById("plate-1")).thenReturn(new Plate().setUserId("owner"));
        assertFalse(service.isModerator("other", "plate-1"));
        assertTrue(service.isModerator("owner", "plate-1"));
    }

    @Test
    void contentManagementUsesTheContentsPlateOnly() {
        assertFalse(service.canManageContent("owner", (Content) null));
        assertFalse(service.canManageContent(null, new Content().setPlateId("plate-1")));
        assertFalse(service.canManageContent("owner", new Content().setPlateId("")));

        when(plateMapper.selectById("plate-1")).thenReturn(new Plate().setUserId("owner"));
        assertTrue(service.canManageContent("owner", new Content().setPlateId("plate-1")));
        assertFalse(service.canManageContent("other", "content-1", "plate-1"));
        assertTrue(service.canManageContent("owner", "content-1", "plate-1"));
        assertFalse(service.canManageContent("owner", "content-1", null));
    }

    @Test
    void appointmentUsesTheUserDomainFacadeForEligibility() {
        PlateModeratorMapper moderatorMapper = mock(PlateModeratorMapper.class);
        ReflectionTestUtils.setField(service, "plateModeratorMapper", moderatorMapper);
        when(plateMapper.selectById("plate-1")).thenReturn(new Plate().setUserId("owner"));
        when(userService.getPublicUserInfo("moderator-1"))
                .thenReturn(new User().setUserId("moderator-1").setUserState(0));

        service.appoint("plate-1", "moderator-1");

        verify(userService).getPublicUserInfo("moderator-1");
        org.mockito.ArgumentCaptor<com.feige.service.domain.content.entity.PlateModerator> captor =
                org.mockito.ArgumentCaptor.forClass(com.feige.service.domain.content.entity.PlateModerator.class);
        verify(moderatorMapper).insert(captor.capture());
        org.junit.jupiter.api.Assertions.assertEquals("plate-1", captor.getValue().getPlateId());
        org.junit.jupiter.api.Assertions.assertEquals("moderator-1", captor.getValue().getUserId());
    }
}
