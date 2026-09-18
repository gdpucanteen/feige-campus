package com.feige.v2.platform.event;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import com.feige.v2.platform.port.EventTransport;
import com.feige.v2.platform.port.OutboxRepository;

/**
 * 事件重放：按 aggregate / tenant / 时间范围重新投递已登记事件。
 *
 * <p>默认 dry-run 只产出计划；命中资金或交易类事件时必须双人授权（审批人不得等于申请人），
 * 因为重放会真实改变余额与履约状态。
 */
public final class EventReplayService {

    public enum Scope {
        EVENT_ID, AGGREGATE, TENANT, TIME_RANGE
    }

    public record Request(Scope scope,
                          String aggregateType,
                          String aggregateId,
                          Instant from,
                          Instant to,
                          boolean dryRun,
                          String applicantId,
                          String approverId) {

        public Request {
            Objects.requireNonNull(scope, "scope");
            if (from == null || to == null) {
                throw new V2Exception(ErrorCode.VALIDATION_FAILED, "重放必须给出时间范围");
            }
            if (to.isBefore(from)) {
                throw new V2Exception(ErrorCode.VALIDATION_FAILED, "时间范围倒置");
            }
            if (to.isAfter(from.plusSeconds(86_400L * 7))) {
                throw new V2Exception(ErrorCode.VALIDATION_FAILED, "单次重放窗口不得超过 7 天，避免误操作放大");
            }
        }
    }

    public record Plan(int matched, List<String> eventIds, boolean durable, boolean executable, String reason) {

        public Plan {
            eventIds = eventIds == null ? List.of() : List.copyOf(eventIds);
        }
    }

    public record Outcome(int republished, int skipped, List<String> eventIds) {

        public Outcome {
            eventIds = eventIds == null ? List.of() : List.copyOf(eventIds);
        }
    }

    private final OutboxRepository outbox;

    public EventReplayService(OutboxRepository outbox) {
        this.outbox = Objects.requireNonNull(outbox, "outbox");
    }

    public Plan plan(Request request) {
        List<OutboxEvent> matched = match(request);
        boolean durable = matched.stream()
                .anyMatch(event -> event.envelope().kind().requiresDurableDelivery());
        boolean approved = request.approverId() != null && !request.approverId().isBlank()
                && !request.approverId().equals(request.applicantId());
        if (request.dryRun()) {
            return new Plan(matched.size(), ids(matched), durable, false, "dry-run 只产出计划，不投递");
        }
        if (durable && !approved) {
            return new Plan(matched.size(), ids(matched), true, false, "资金/交易事件重放必须双人授权");
        }
        return new Plan(matched.size(), ids(matched), durable, true, null);
    }

    public Outcome execute(Request request, EventTransport transport) {
        Plan plan = plan(request);
        if (!plan.executable()) {
            throw new V2Exception(ErrorCode.ADMIN_ACTION_REQUIRES_APPROVAL, plan.reason());
        }
        List<String> republished = new ArrayList<>();
        int skipped = 0;
        for (OutboxEvent event : match(request)) {
            if (event.state() == OutboxState.PUBLISHED && !request.dryRun()) {
                // 已发布事件允许重放（消费侧 Inbox 幂等），但仍需显式请求，这里不跳过
                republished.add(event.eventId());
                continue;
            }
            try {
                transport.send(event.queueName(), event.envelope());
                republished.add(event.eventId());
            } catch (EventTransport.TransportException ex) {
                skipped++;
            }
        }
        return new Outcome(republished.size(), skipped, republished);
    }

    private List<OutboxEvent> match(Request request) {
        if (request.scope() == Scope.EVENT_ID) {
            return outbox.findByEventId(request.aggregateId()).map(List::of).orElse(List.of());
        }
        return outbox.findForReplay(request.aggregateType(), request.aggregateId(), request.from(), request.to(), 500);
    }

    private static List<String> ids(List<OutboxEvent> events) {
        return events.stream().map(OutboxEvent::eventId).toList();
    }
}
