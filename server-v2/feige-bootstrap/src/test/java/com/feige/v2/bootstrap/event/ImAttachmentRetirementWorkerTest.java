package com.feige.v2.bootstrap.event;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.time.Duration;
import java.util.List;

import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.platform.media.MediaApplicationService;
import com.feige.v2.platform.media.MediaApplicationService.MessageAttachmentRetirement;
import com.feige.v2.social.port.ImRetentionPort;
import com.feige.v2.social.port.ImRetentionPort.AttachmentRetirement;
import org.junit.jupiter.api.Test;

class ImAttachmentRetirementWorkerTest {
    private final ImRetentionPort retention = mock(ImRetentionPort.class);
    private final MediaApplicationService media = mock(MediaApplicationService.class);
    private final Instant now = Instant.parse("2026-11-30T00:00:00Z");
    private final ImAttachmentRetirementWorker worker = new ImAttachmentRetirementWorker(
            retention, media, TimeProvider.mutable(now));

    @Test
    void retiresUnreferencedAttachmentAndStartsByteReclaim() {
        AttachmentRetirement task = task();
        when(retention.claimAttachmentRetirements(eq(now), any(), anyInt())).thenReturn(List.of(task));
        when(media.prepareMessageAttachmentRetirement(task.tenantId(), task.mediaId())).thenReturn(MessageAttachmentRetirement.RETIRED);
        when(media.reclaimRetired(task.mediaId())).thenReturn(1);
        when(retention.completeAttachmentRetirement(task.messageId(), task.token(), now)).thenReturn(true);

        worker.runOnce();

        verify(retention).completeAttachmentRetirement(task.messageId(), task.token(), now);
        verify(media).reclaimRetired(task.mediaId());
    }

    @Test
    void mediaFailureLeavesTaskForLeaseRetry() {
        AttachmentRetirement task = task();
        when(retention.claimAttachmentRetirements(eq(now), any(), anyInt())).thenReturn(List.of(task));
        doThrow(new IllegalStateException("storage unavailable"))
                .when(media).prepareMessageAttachmentRetirement(task.tenantId(), task.mediaId());

        worker.runOnce();

        verify(retention, never()).completeAttachmentRetirement(task.messageId(), task.token(), now);
        verify(retention).deferAttachmentRetirement(task.messageId(), task.token(), now, Duration.ofMinutes(5));
        verify(media, never()).reclaimRetired(any());
    }

    @Test
    void storageFailureLeavesRetirementTaskForRetry() {
        AttachmentRetirement task = task();
        when(retention.claimAttachmentRetirements(eq(now), any(), anyInt())).thenReturn(List.of(task));
        when(media.prepareMessageAttachmentRetirement(task.tenantId(), task.mediaId())).thenReturn(MessageAttachmentRetirement.RETIRED);
        doThrow(new IllegalStateException("storage unavailable"))
                .when(media).reclaimRetired(task.mediaId());

        worker.runOnce();

        verify(retention, never()).completeAttachmentRetirement(task.messageId(), task.token(), now);
        verify(retention).deferAttachmentRetirement(task.messageId(), task.token(), now, Duration.ofMinutes(5));
    }

    @Test
    void leaseContentionDoesNotAcknowledgeUndeletedAttachment() {
        AttachmentRetirement task = task();
        when(retention.claimAttachmentRetirements(eq(now), any(), anyInt())).thenReturn(List.of(task));
        when(media.prepareMessageAttachmentRetirement(task.tenantId(), task.mediaId())).thenReturn(MessageAttachmentRetirement.RETIRED);

        worker.runOnce();

        verify(media).reclaimRetired(task.mediaId());
        verify(retention, never()).completeAttachmentRetirement(task.messageId(), task.token(), now);
        verify(retention).deferAttachmentRetirement(task.messageId(), task.token(), now, Duration.ofMinutes(5));
    }

    @Test
    void refusedRetirementDoesNotStartPhysicalDeletion() {
        AttachmentRetirement task = task();
        when(retention.claimAttachmentRetirements(eq(now), any(), anyInt())).thenReturn(List.of(task));
        when(media.prepareMessageAttachmentRetirement(task.tenantId(), task.mediaId())).thenReturn(MessageAttachmentRetirement.DEFERRED);

        worker.runOnce();

        verify(media, never()).reclaimRetired(any());
        verify(retention).deferAttachmentRetirement(task.messageId(), task.token(), now, Duration.ofMinutes(5));
    }

    @Test
    void replayAcknowledgesAnAlreadyRemovedObject() {
        AttachmentRetirement task = task();
        when(retention.claimAttachmentRetirements(eq(now), any(), anyInt())).thenReturn(List.of(task));
        when(media.prepareMessageAttachmentRetirement(task.tenantId(), task.mediaId())).thenReturn(MessageAttachmentRetirement.MISSING);
        when(retention.completeAttachmentRetirement(task.messageId(), task.token(), now)).thenReturn(true);

        worker.runOnce();

        verify(retention).completeAttachmentRetirement(task.messageId(), task.token(), now);
        verify(media, never()).reclaimRetired(any());
    }

    @Test
    void laterFailuresBackOffWithoutBlockingNewTasks() {
        AttachmentRetirement task = new AttachmentRetirement(
                PublicId.random(), 7301L, PublicId.random(), PublicId.random(), 4);
        when(retention.claimAttachmentRetirements(eq(now), any(), anyInt())).thenReturn(List.of(task));
        when(media.prepareMessageAttachmentRetirement(task.tenantId(), task.mediaId())).thenReturn(MessageAttachmentRetirement.RETIRED);
        doThrow(new IllegalStateException("storage unavailable"))
                .when(media).reclaimRetired(task.mediaId());

        worker.runOnce();

        verify(retention).deferAttachmentRetirement(task.messageId(), task.token(), now, Duration.ofMinutes(40));
    }

    private static AttachmentRetirement task() {
        return new AttachmentRetirement(PublicId.random(), 7301L, PublicId.random(), PublicId.random(), 1);
    }
}
