package com.feige.service;

import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.feige.service.domain.operation.entity.PageTemplate;
import com.feige.service.domain.operation.entity.PageTemplateReleaseOutbox;
import com.feige.service.domain.operation.entity.PageTemplateRevision;
import com.feige.service.domain.operation.mapper.PageTemplateMapper;
import com.feige.service.domain.operation.mapper.PageTemplateReleaseOutboxMapper;
import com.feige.service.domain.operation.mapper.PageTemplateRevisionMapper;
import com.feige.service.domain.operation.service.impl.PageTemplateReleaseOutboxWorker;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.LocalDateTime;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PageTemplateReleaseOutboxWorkerTest {

    @Mock private PageTemplateReleaseOutboxMapper outboxMapper;
    @Mock private PageTemplateMapper pageTemplateMapper;
    @Mock private PageTemplateRevisionMapper revisionMapper;
    @Mock private StringRedisTemplate redisTemplate;
    @Mock private ValueOperations<String, String> valueOperations;

    @Test
    void processDueReleases_reclaimsExpiredProcessingAndMarksSuccess() {
        PageTemplateReleaseOutbox outbox = new PageTemplateReleaseOutbox()
                .setId(11L).setReleaseId("release-1").setTemplateId(1L).setRevisionId(101L)
                .setSchoolId(7).setState("PROCESSING").setAttempts(2)
                .setNextAttemptAt(LocalDateTime.now().minusSeconds(1));
        PageTemplate page = new PageTemplate().setId(1L).setPageKey("home").setSchoolId(7)
                .setStatus(1).setUpdateTime(LocalDateTime.now());
        PageTemplateRevision revision = new PageTemplateRevision().setId(101L).setTemplateId(1L)
                .setSchema("{\"schemaVersion\":1,\"blocks\":[]}");
        when(outboxMapper.selectList(any())).thenReturn(List.of(outbox));
        when(outboxMapper.update(any(UpdateWrapper.class))).thenReturn(1);
        when(pageTemplateMapper.selectById(1L)).thenReturn(page);
        when(revisionMapper.selectById(101L)).thenReturn(revision);
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);

        new PageTemplateReleaseOutboxWorker(outboxMapper, pageTemplateMapper, revisionMapper,
                redisTemplate, new ObjectMapper().registerModule(new JavaTimeModule())).processDueReleases();

        verify(outboxMapper, times(2)).update(any(UpdateWrapper.class));
        verify(valueOperations, times(4)).set(any(String.class), any(String.class), anyLong(), any());
    }

    @Test
    void processDueReleases_stopsAfterMaxAttemptsUsingClaimedAttemptCount() {
        PageTemplateReleaseOutbox outbox = new PageTemplateReleaseOutbox()
                .setId(12L).setReleaseId("release-2").setTemplateId(99L).setRevisionId(999L)
                .setState("PENDING").setAttempts(7).setNextAttemptAt(LocalDateTime.now().minusSeconds(1));
        when(outboxMapper.selectList(any())).thenReturn(List.of(outbox));
        when(outboxMapper.update(any(UpdateWrapper.class))).thenReturn(1);
        when(pageTemplateMapper.selectById(99L)).thenReturn(null);

        new PageTemplateReleaseOutboxWorker(outboxMapper, pageTemplateMapper, revisionMapper,
                redisTemplate, new ObjectMapper()).processDueReleases();

        verify(outboxMapper, times(2)).update(any(UpdateWrapper.class));
    }
}
