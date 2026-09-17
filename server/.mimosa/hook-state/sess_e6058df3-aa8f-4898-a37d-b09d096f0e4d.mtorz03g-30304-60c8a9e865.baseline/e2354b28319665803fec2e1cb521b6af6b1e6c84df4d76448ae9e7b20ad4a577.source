package com.feige.service.domain.operation.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.feige.service.domain.operation.entity.PageTemplate;
import com.feige.service.domain.operation.entity.PageTemplateReleaseOutbox;
import com.feige.service.domain.operation.entity.PageTemplateRevision;
import com.feige.service.domain.operation.mapper.PageTemplateMapper;
import com.feige.service.domain.operation.mapper.PageTemplateReleaseOutboxMapper;
import com.feige.service.domain.operation.mapper.PageTemplateRevisionMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** Retries durable page release cache updates after the DB transaction commits. */
@Slf4j
@Component
@RequiredArgsConstructor
public class PageTemplateReleaseOutboxWorker {

    private static final String PREFIX = "page:template:";
    private static final int MAX_ATTEMPTS = 8;
    /** Lease prevents a crashed worker from leaving an event permanently stuck in PROCESSING. */
    private static final long PROCESSING_LEASE_SECONDS = 60L;

    private final PageTemplateReleaseOutboxMapper outboxMapper;
    private final PageTemplateMapper pageTemplateMapper;
    private final PageTemplateRevisionMapper revisionMapper;
    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;

    @Scheduled(fixedDelayString = "${feige.page-release-outbox.delay-ms:5000}")
    @SchedulerLock(name = "pageTemplateReleaseOutbox", lockAtMostFor = "PT30S", lockAtLeastFor = "PT1S")
    @Transactional
    public void processDueReleases() {
        LocalDateTime now = LocalDateTime.now();
        List<PageTemplateReleaseOutbox> due = outboxMapper.selectList(new LambdaQueryWrapper<PageTemplateReleaseOutbox>()
                .in(PageTemplateReleaseOutbox::getState, "PENDING", "PROCESSING")
                .le(PageTemplateReleaseOutbox::getNextAttemptAt, now)
                .orderByAsc(PageTemplateReleaseOutbox::getNextAttemptAt)
                .last("LIMIT 20"));
        for (PageTemplateReleaseOutbox outbox : due) {
            if (!claim(outbox)) continue;
            try {
                refreshCache(outbox);
                markSucceeded(outbox);
            } catch (Exception error) {
                markFailedOrRetry(outbox, error);
            }
        }
    }

    private boolean claim(PageTemplateReleaseOutbox outbox) {
        LocalDateTime now = LocalDateTime.now();
        int attempts = (outbox.getAttempts() == null ? 0 : outbox.getAttempts()) + 1;
        boolean claimed = outboxMapper.update(new UpdateWrapper<PageTemplateReleaseOutbox>()
                .eq("id", outbox.getId())
                .in("state", "PENDING", "PROCESSING")
                .le("next_attempt_at", now)
                .set("state", "PROCESSING")
                .set("attempts", attempts)
                .set("next_attempt_at", now.plusSeconds(PROCESSING_LEASE_SECONDS))) > 0;
        if (claimed) outbox.setAttempts(attempts).setState("PROCESSING");
        return claimed;
    }

    private void refreshCache(PageTemplateReleaseOutbox outbox) throws Exception {
        PageTemplate page = pageTemplateMapper.selectById(outbox.getTemplateId());
        PageTemplateRevision revision = revisionMapper.selectById(outbox.getRevisionId());
        if (page == null || revision == null || !Integer.valueOf(1).equals(page.getStatus())) {
            throw new IllegalStateException("published page revision no longer exists");
        }
        PageTemplate cachedPage = page.setSchema(revision.getSchema());
        String json = objectMapper.writeValueAsString(cachedPage);
        String scope = String.valueOf(page.getSchoolId() == null ? 0 : page.getSchoolId());
        String base = PREFIX + scope + ":" + page.getPageKey();
        redisTemplate.opsForValue().set(base + ":r" + revision.getId(), json, 7, TimeUnit.DAYS);
        redisTemplate.opsForValue().set(base + ":current_revision", String.valueOf(revision.getId()), 8, TimeUnit.DAYS);
        String legacyVersion = page.getUpdateTime() == null ? "0" : String.valueOf(page.getUpdateTime().toEpochSecond(ZoneOffset.UTC));
        redisTemplate.opsForValue().set(base + ":v" + legacyVersion, json, 7, TimeUnit.DAYS);
        redisTemplate.opsForValue().set(base + ":current_version", legacyVersion, 8, TimeUnit.DAYS);
    }

    private void markSucceeded(PageTemplateReleaseOutbox outbox) {
        outboxMapper.update(new UpdateWrapper<PageTemplateReleaseOutbox>().eq("id", outbox.getId())
                .eq("state", "PROCESSING").set("state", "SUCCEEDED")
                .set("next_attempt_at", null).set("processed_at", LocalDateTime.now()));
    }

    private void markFailedOrRetry(PageTemplateReleaseOutbox outbox, Exception error) {
        int attempts = outbox.getAttempts() == null ? 1 : outbox.getAttempts();
        boolean exhausted = attempts >= MAX_ATTEMPTS;
        long delaySeconds = Math.min(3600L, 1L << Math.min(attempts, 10));
        outboxMapper.update(new UpdateWrapper<PageTemplateReleaseOutbox>().eq("id", outbox.getId())
                .eq("state", "PROCESSING").set("state", exhausted ? "FAILED" : "PENDING")
                .set("next_attempt_at", LocalDateTime.now().plusSeconds(delaySeconds))
                .set("last_error", truncate(error.getMessage())));
        log.warn("page release outbox {} {}: {}", outbox.getReleaseId(), exhausted ? "failed" : "scheduled retry", error.getMessage());
    }

    private String truncate(String value) {
        if (value == null) return "unknown error";
        return value.length() <= 1000 ? value : value.substring(0, 1000);
    }
}
