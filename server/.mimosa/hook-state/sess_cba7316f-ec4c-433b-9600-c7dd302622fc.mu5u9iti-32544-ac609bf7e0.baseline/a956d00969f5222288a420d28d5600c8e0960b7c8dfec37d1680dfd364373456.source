package com.feige.service;

import com.feige.common.event.ContentPublishedEvent;
import com.feige.common.event.DomainEvent;
import com.feige.service.config.BusinessMetrics;
import com.feige.service.config.DomainEventMetricsListener;
import com.feige.service.domain.social.service.ScoreRecordService;
import com.feige.service.domain.user.event.GrowthScoreEventListener;
import com.feige.service.domain.user.service.UserLevelService;
import com.feige.service.templates.ControllerTemplate;
import com.feige.service.templates.TemplateService;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TemplateAndEventListenerTest {

    @Test
    void templateControllerDelegatesCommandsAndWrapsResults() {
        TemplateService templates = mock(TemplateService.class);
        ControllerTemplate controller = new ControllerTemplate(templates);
        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getAttribute("userId")).thenReturn("user-1");
        when(templates.create("name", "user-1")).thenReturn("template-1");
        when(templates.getById("template-1")).thenReturn("payload");

        ControllerTemplate.CreateRequest create = new ControllerTemplate.CreateRequest();
        create.setName("name");
        ControllerTemplate.UpdateRequest update = new ControllerTemplate.UpdateRequest();
        update.setName("renamed");

        assertEquals("template-1", controller.create(create, request).getData());
        assertEquals("payload", controller.getById("template-1").getData());
        assertNotNull(controller.update("template-1", update));
        assertNotNull(controller.delete("template-1", request));
        verify(templates).update("template-1", "renamed");
        verify(templates).delete("template-1", "user-1");
    }

    @Test
    void growthListenerAwardsGrowthAndScoreAndSurvivesDependencyFailure() {
        UserLevelService levels = mock(UserLevelService.class);
        ScoreRecordService scores = mock(ScoreRecordService.class);
        GrowthScoreEventListener listener = new GrowthScoreEventListener(levels, scores);
        ContentPublishedEvent event = new ContentPublishedEvent("content-1", "user-1", 1, "title");

        assertDoesNotThrow(() -> listener.onContentPublished(event));
        verify(levels).addGrowth("user-1", 5, "post", 1);
        verify(scores).addScore("user-1", 1, "content-1", 10);

        doThrow(new IllegalStateException("score store down")).when(scores)
                .addScore(eq("user-1"), eq(1), eq("content-1"), eq(10));
        assertDoesNotThrow(() -> listener.onContentPublished(event));
    }

    @Test
    void metricsListenerCountsEventsAndToleratesMetricsFailure() {
        BusinessMetrics metrics = mock(BusinessMetrics.class);
        DomainEventMetricsListener listener = new DomainEventMetricsListener(metrics);
        DomainEvent event = new ContentPublishedEvent("content-1", "user-1", 1, "title");

        listener.onDomainEvent(event);
        verify(metrics).incrementEventPublished(event.getEventType());
        assertDoesNotThrow(() -> listener.onContentPublished((ContentPublishedEvent) event));

        doThrow(new IllegalStateException("metrics unavailable")).when(metrics)
                .incrementEventPublished(any());
        assertDoesNotThrow(() -> listener.onDomainEvent(event));
    }
}
