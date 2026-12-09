package com.feige.v2.platform.operation;

import java.time.Duration;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.function.LongFunction;

import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.platform.port.FeedbackFollowUpRepository;
import com.feige.v2.platform.port.FeedbackFollowUpRepository.Source;
import com.feige.v2.platform.port.FeedbackFollowUpRepository.Supplement;
import com.feige.v2.platform.port.FeedbackTicketRepository;

/** Ordinary support context and submitter text. Private message evidence is governed separately. */
public final class FeedbackFollowUpService {
    public static final int MAX_SUPPLEMENTS = 20;

    @FunctionalInterface
    public interface SourceAccess {
        void requireAccessible(ActiveTenant actor, Source source);
    }

    public record FollowUp(Source source, List<Supplement> supplements, boolean canSupplement) {
        public FollowUp { supplements = List.copyOf(supplements); }
    }

    public record SupportWindows(Duration response, Duration resolution) {
    }

    private final OperationApplicationService operations;
    private final FeedbackTicketRepository tickets;
    private final FeedbackFollowUpRepository followUps;
    private final SourceAccess sources;
    private final UnitOfWork transactions;
    private final TimeProvider time;
    private final LongFunction<SupportWindows> supportWindows;

    public FeedbackFollowUpService(OperationApplicationService operations, FeedbackTicketRepository tickets,
            FeedbackFollowUpRepository followUps, SourceAccess sources, UnitOfWork transactions, TimeProvider time,
            LongFunction<SupportWindows> supportWindows) {
        this.operations = operations;
        this.tickets = tickets;
        this.followUps = followUps;
        this.sources = sources;
        this.transactions = transactions;
        this.time = time;
        this.supportWindows = supportWindows;
    }

    public FeedbackTicket submit(ActiveTenant actor, String category, String body, Source source, IdempotencyKey key) {
        return transactions.inTransaction(() -> {
            SupportWindows windows = supportWindows.apply(actor.tenantId());
            FeedbackTicket ticket = operations.submitFeedback(actor, category, body,
                    key.scopedTo(actor.actorId(), "feedback.secondhand.submit"),
                    windows.response(), windows.resolution());
            var existing = followUps.source(actor.tenantId(), ticket.id());
            if (existing.isPresent()) {
                if (!existing.get().equals(source) || !ticket.kind().equals(category) || !ticket.detail().equals(body.trim())) {
                    throw reusedKey();
                }
                return ticket;
            }
            sources.requireAccessible(actor, source);
            followUps.link(actor.tenantId(), ticket.id(), source);
            return ticket;
        });
    }

    public FollowUp mine(ActiveTenant actor, PublicId ticketId) {
        return view(requireTicket(actor, ticketId, true, false));
    }

    public FollowUp forSupport(ActiveTenant actor, PublicId ticketId) {
        operations.requireFeedbackStaff(actor);
        return view(requireTicket(actor, ticketId, false, false));
    }

    public Supplement supplement(ActiveTenant actor, PublicId ticketId, String body, IdempotencyKey key) {
        String text = body.trim();
        if (text.isBlank() || text.length() > 4000) {
            throw ErrorCode.VALIDATION_FAILED.of("工单补充说明须为 1 至 4000 字符");
        }
        return transactions.inTransaction(() -> {
            FeedbackTicket ticket = requireTicket(actor, ticketId, true, true);
            var existing = followUps.findByKey(ticket.tenantId(), ticket.id(), key.value());
            if (existing.isPresent()) {
                if (!existing.get().body().equals(text)) throw reusedKey();
                return existing.get();
            }
            if (ticket.closed()) throw ErrorCode.CONFLICT.of("工单已结案，无法补充说明");
            if (followUps.supplementCount(ticket.tenantId(), ticket.id()) >= MAX_SUPPLEMENTS) {
                throw ErrorCode.QUOTA_EXCEEDED.of("此工单的补充说明已达上限");
            }
            var supplement = new Supplement(PublicId.random(), text, time.now().truncatedTo(ChronoUnit.MICROS));
            followUps.append(ticket.tenantId(), ticket.id(), actor.actorId(), key.value(), supplement);
            return supplement;
        });
    }

    private FeedbackTicket requireTicket(ActiveTenant actor, PublicId ticketId, boolean ownerOnly, boolean lock) {
        var ticket = lock ? tickets.findByIdInTenantForUpdate(actor.tenantId(), ticketId)
                : tickets.findByIdInTenant(actor.tenantId(), ticketId);
        return ticket.filter(value -> value.tenantId() == actor.tenantId() && value.accountId() != null)
                .filter(value -> !"APPEAL".equals(value.kind()))
                .filter(value -> !ownerOnly || actor.actorId().equals(value.accountId()))
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("反馈工单不存在"));
    }

    private FollowUp view(FeedbackTicket ticket) {
        var source = followUps.source(ticket.tenantId(), ticket.id()).orElse(null);
        var supplements = followUps.supplements(ticket.tenantId(), ticket.id(), MAX_SUPPLEMENTS);
        return new FollowUp(source, supplements, !ticket.closed() && supplements.size() < MAX_SUPPLEMENTS);
    }

    private static RuntimeException reusedKey() {
        return ErrorCode.CONFLICT.of("同一幂等键不能用于不同工单内容");
    }
}
