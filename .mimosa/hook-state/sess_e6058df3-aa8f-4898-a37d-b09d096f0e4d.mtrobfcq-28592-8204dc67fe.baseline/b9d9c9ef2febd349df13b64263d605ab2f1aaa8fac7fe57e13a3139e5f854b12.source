package com.feige.service;

import com.feige.service.domain.content.entity.Content;
import com.feige.service.domain.content.entity.Plate;
import com.feige.service.domain.content.mapper.PlateMapper;
import com.feige.service.domain.content.service.PlateModeratorService;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PlateModeratorServiceTest {

    private final PlateMapper plateMapper = mock(PlateMapper.class);
    private final PlateModeratorService service = new PlateModeratorService(plateMapper);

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
}
