package com.feige.v2.bootstrap.event;

import com.feige.v2.commerce.port.SecondhandOrderRepository;
import com.feige.v2.commerce.port.TimeoutFailureLedger;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import java.util.Objects;
import org.jooq.DSLContext;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public final class SecondhandArbitrationProjectionWorker {
    private static final String KIND = "SECONDHAND_CASE_PROJECTION";
    private static final TimeoutFailureLedger.AggregateType TYPE = TimeoutFailureLedger.AggregateType.SECONDHAND_ORDER;
    private static final String INVALID = """
            (has_open_case is null or has_unexecuted_case is null
              or not (open_case_document_sha256 <=> unhex(sha2(arbitrations_ciphertext,256)))
              or evidence_media_index_complete=0)
            """;
    private final DSLContext dsl;
    private final SecondhandOrderRepository orders;
    private final TimeoutFailureLedger ledger;
    private final TimeoutFailureLedger.Policy policy;
    private final TimeProvider clock;
    private final UnitOfWork unitOfWork;
    private final int limit;
    private PublicId cursor;

    public SecondhandArbitrationProjectionWorker(DSLContext dsl, SecondhandOrderRepository orders,
            TimeoutFailureLedger ledger, TimeoutFailureLedger.Policy policy, TimeProvider clock,
            UnitOfWork unitOfWork,
            @Value("${feige.v2.commerce.timeout.batch-size:100}") int batchSize) {
        this.dsl = Objects.requireNonNull(dsl);
        this.orders = Objects.requireNonNull(orders);
        this.ledger = Objects.requireNonNull(ledger);
        this.policy = Objects.requireNonNull(policy);
        this.clock = Objects.requireNonNull(clock);
        this.unitOfWork = Objects.requireNonNull(unitOfWork);
        if (batchSize < 1) throw new IllegalArgumentException("positive batch size required");
        this.limit = Math.min(200, batchSize);
    }

    @Scheduled(fixedDelayString = "${feige.v2.commerce.timeout.poll-interval:30s}")
    public synchronized void tick() {
        var query = "select tenant_id,order_id from secondhand_order_arbitration force index(primary)";
        var rows = cursor == null ? dsl.fetch(query + " order by order_id limit ?", limit)
                : dsl.fetch(query + " where order_id>? order by order_id limit ?", UuidBytes.toBytes(cursor.uuid()), limit);
        var keys = rows.map(r -> PublicId.of(UuidBytes.fromBytes(r.get("order_id", byte[].class))));
        var now = clock.now();
        cursor = keys.size() == limit ? keys.getLast() : null;
        java.util.Set<PublicId> deferred;
        try {
            deferred = ledger.notDue(KIND, TYPE, keys, now);
        } catch (RuntimeException ex) {
            LoggerFactory.getLogger(getClass()).warn("arbitration projection retry lookup failed", ex);
            return;
        }
        for (var row : rows) {
            var id = PublicId.of(UuidBytes.fromBytes(row.get("order_id", byte[].class)));
            if (deferred.contains(id)) continue;
            try {
                repair(row.get("tenant_id", Long.class), id);

            } catch (RuntimeException ex) {
                try {
                    ledger.recordFailure(new TimeoutFailureLedger.Failure(KIND, TYPE, id,
                            ex.getClass().getSimpleName(), null, "arbitration projection repair failed", now), policy);
                } catch (RuntimeException ledgerError) {
                    LoggerFactory.getLogger(getClass()).warn("arbitration projection failure ledger write failed for {}", id, ledgerError);
                }
                LoggerFactory.getLogger(getClass()).warn("arbitration projection repair failed for {} ({})", id,
                        ex.getClass().getSimpleName());
                continue;
            }
            try {
                ledger.clear(KIND, TYPE, id);
            } catch (RuntimeException ex) {
                LoggerFactory.getLogger(getClass()).warn("arbitration projection failure ledger clear failed for {}", id, ex);
            }
        }
    }

    private void repair(long tenant, PublicId id) {
        unitOfWork.inTransaction(() -> {
            repairInTransaction(tenant, id);
            return null;
        });
    }

    private void repairInTransaction(long tenant, PublicId id) {
        byte[] key = UuidBytes.toBytes(id.uuid());
        var row = dsl.fetchOne("select arbitrations_ciphertext,evidence_media_index_complete "
                + "from secondhand_order_arbitration "
                + "where tenant_id=? and order_id=? and " + INVALID, tenant, key);
        if (row == null) return;
        byte[] captured = row.get(0, byte[].class);
        if (captured == null || captured.length == 0) throw new IllegalStateException("empty arbitration ciphertext");
        var order = orders.findByIdInTenant(id, tenant);
        boolean open = order.map(value -> value.hasOpenArbitration()).orElse(false);
        boolean unexecuted = order.map(value -> value.hasUnexecutedArbitration()).orElse(false);
        dsl.execute("""
                update secondhand_order_arbitration d set has_open_case=?,has_unexecuted_case=?,
                  open_case_document_sha256=unhex(sha2(arbitrations_ciphertext,256))
                where tenant_id=? and order_id=? and arbitrations_ciphertext=?
                  and exists(select 1 from secondhand_order s where s.id=d.order_id and s.tenant_id=d.tenant_id)
                """, open, unexecuted, tenant, key, captured);
        if (Boolean.TRUE.equals(row.get(1, Boolean.class))) return;
        var source = order.orElseThrow(() -> new IllegalStateException("arbitration order missing for evidence index"));
        for (var arbitration : source.arbitrations()) {
            for (var evidence : arbitration.evidences()) {
                PublicId mediaId = resolveEvidenceMedia(tenant, evidence.fileReference());
                dsl.execute("""
                        insert into secondhand_arbitration_evidence_media
                          (tenant_id,order_id,evidence_id,media_id,created_at)
                        values (?,?,?,?,?)
                        on duplicate key update media_id=if(media_id=values(media_id),media_id,null)
                        """, tenant, key, UuidBytes.toBytes(evidence.evidenceId().uuid()),
                        UuidBytes.toBytes(mediaId.uuid()),
                        java.time.LocalDateTime.ofInstant(evidence.at(), java.time.ZoneOffset.UTC));
            }
        }
        dsl.execute("""
                update secondhand_order_arbitration
                set evidence_media_index_complete=1
                where tenant_id=? and order_id=? and arbitrations_ciphertext=?
                """, tenant, key, captured);
    }

    private PublicId resolveEvidenceMedia(long tenant, String reference) {
        var matches = PublicId.isValid(reference)
                ? dsl.fetch("select id from media_object where tenant_id=? and id=? "
                                + "and deleted_at is null and delete_lease_token is null limit 1 for update",
                        tenant, UuidBytes.toBytes(PublicId.parse(reference).uuid()))
                : findLegacyObjectKey(tenant, reference);
        if (matches.size() != 1) {
            throw new IllegalStateException("legacy arbitration evidence path has no unique managed media");
        }
        return PublicId.of(UuidBytes.fromBytes(matches.getFirst().get(0, byte[].class)));
    }

    private org.jooq.Result<org.jooq.Record> findLegacyObjectKey(long tenant, String reference) {
        String objectKey = reference.startsWith("oss://") ? reference.substring("oss://".length()) : reference;
        return dsl.fetch("select id from media_object where tenant_id=? and object_key in (?,?) "
                        + "and deleted_at is null and delete_lease_token is null "
                        + "limit 2 for update", tenant, reference, objectKey);
    }
}

