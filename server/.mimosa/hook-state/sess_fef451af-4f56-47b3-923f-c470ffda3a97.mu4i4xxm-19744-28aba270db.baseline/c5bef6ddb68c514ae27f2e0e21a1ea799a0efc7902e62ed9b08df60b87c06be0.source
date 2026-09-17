package com.feige.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.feige.common.exception.BusinessException;
import com.feige.common.result.ErrorCode;
import com.feige.service.domain.operation.entity.PageTemplate;
import com.feige.service.domain.operation.entity.PageTemplateRevision;
import com.feige.service.domain.operation.mapper.PageTemplateMapper;
import com.feige.service.domain.operation.mapper.PageTemplateReleaseOutboxMapper;
import com.feige.service.domain.operation.mapper.PageTemplateRevisionMapper;
import com.feige.service.domain.operation.service.PageTemplateDraftCommand;
import com.feige.service.domain.operation.service.impl.PageTemplateServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PageTemplateServiceBoundaryTest extends MybatisPlusTestBase {

    @Mock private StringRedisTemplate redisTemplate;
    @Mock private PageTemplateMapper pageTemplateMapper;
    @Mock private PageTemplateRevisionMapper revisionMapper;
    @Mock private PageTemplateReleaseOutboxMapper outboxMapper;

    private PageTemplateServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new PageTemplateServiceImpl(redisTemplate, new ObjectMapper(), revisionMapper, outboxMapper);
        ReflectionTestUtils.setField(service, "baseMapper", pageTemplateMapper);
    }

    @Test
    void saveDraftRejectsBlankIdentityAndUnsafeSchemaBeforePersistence() {
        BusinessException blankName = assertThrows(BusinessException.class,
                () -> service.saveDraft(new PageTemplateDraftCommand(null, " ", "home", 1, 1,
                        "{\"blocks\":[]}", null, null, "admin")));
        assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), blankName.getCode());

        BusinessException unsafeUrl = assertThrows(BusinessException.class,
                () -> service.saveDraft(new PageTemplateDraftCommand(null, "Home", "home", 1, 1,
                        "{\"schemaVersion\":1,\"blocks\":[{\"id\":\"b1\",\"type\":\"button\",\"props\":{\"actionUrl\":\"javascript:alert(1)\"}}]}",
                        null, null, "admin")));
        assertEquals(ErrorCode.VALIDATION_ERROR.getCode(), unsafeUrl.getCode());
    }

    @Test
    void getVersionRejectsRevisionBelongingToAnotherTemplate() {
        when(pageTemplateMapper.selectById(1L)).thenReturn(new PageTemplate().setId(1L).setSchoolId(1));
        when(revisionMapper.selectById(9L)).thenReturn(new PageTemplateRevision().setId(9L).setTemplateId(2L));

        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.getVersion(1L, 9L, 1));

        assertEquals(ErrorCode.NOT_FOUND.getCode(), exception.getCode());
    }
}
