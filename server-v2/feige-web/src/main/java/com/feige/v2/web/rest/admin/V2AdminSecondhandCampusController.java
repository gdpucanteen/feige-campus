package com.feige.v2.web.rest.admin;

import java.util.List;
import java.util.HexFormat;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.stream.Collectors;

import com.feige.v2.commerce.application.SecondhandCampusService;
import com.feige.v2.commerce.application.SecondhandCampusService.Campus;
import com.feige.v2.commerce.application.SecondhandCampusService.Directory;
import com.feige.v2.identity.port.IdempotentRequestLog;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.platform.operation.AdminAuditService;
import com.feige.v2.web.config.V2ApprovalJson;
import com.feige.v2.web.error.TraceIdFilter;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v2/admin/secondhand/campuses")
public class V2AdminSecondhandCampusController {
    private final SecondhandCampusService campuses;
    private final UnitOfWork transactions;
    private final AdminAuditService audit;
    private final IdempotentRequestLog idempotency;
    private final V2ApprovalJson receipts;
    private final TimeProvider time;

    public V2AdminSecondhandCampusController(SecondhandCampusService campuses, UnitOfWork transactions,
            AdminAuditService audit, IdempotentRequestLog idempotency, V2ApprovalJson receipts, TimeProvider time) {
        this.campuses = campuses;
        this.transactions = transactions;
        this.audit = audit;
        this.idempotency = idempotency;
        this.receipts = receipts;
        this.time = time;
    }

    @GetMapping
    public Directory directory(HttpServletRequest request) {
        return campuses.directory(V2AdminRequests.administrator(request).tenantId(), false);
    }

    @PutMapping
    public Directory save(@Valid @RequestBody DirectoryRequest body, HttpServletRequest request) {
        var actor = V2AdminRequests.schoolAdministrator(request);
        var key = V2Requests.idempotencyKey(request);
        if (key == null) {
            throw ErrorCode.VALIDATION_FAILED.of("更新校区目录需要 Idempotency-Key");
        }
        String scopedKey = key.scopedTo(actor.tenantId() + ":" + actor.actorId().value(), "secondhand.campus-directory");
        String fingerprint = fingerprint(body);
        return transactions.inTransaction(() -> {
            var now = time.now();
            if (!idempotency.tryReserve(scopedKey, fingerprint, now)) {
                var previous = idempotency.find(scopedKey)
                        .orElseThrow(() -> ErrorCode.IDEMPOTENT_REPLAY.of("同一校区目录请求正在处理"));
                if (!fingerprint.equals(previous.requestFingerprint())) {
                    throw ErrorCode.IDEMPOTENT_KEY_REUSED.of("幂等键被不同校区目录请求复用");
                }
                if (previous.resultRef() == null) {
                    throw ErrorCode.IDEMPOTENT_REPLAY.of("同一校区目录请求正在处理");
                }
                return receipts.read(previous.resultRef(), Directory.class);
            }
            var previous = campuses.directory(actor.tenantId(), false);
            var saved = campuses.save(actor.tenantId(), previous, body.expectedVersion(), body.campuses().stream()
                    .map(row -> new Campus(row.id(), row.name(), row.enabled())).toList());
            audit.record(actor, AdminAuditService.SensitiveAction.SECONDHAND_SETTINGS_UPDATE,
                    "secondhand_campus_directory", null, body.reason(), null, summary(previous), summary(saved),
                    V2AdminRequests.clientIp(request), TraceIdFilter.of(request));
            idempotency.complete(scopedKey, fingerprint, receipts.write(saved), now);
            return saved;
        });
    }

    private String fingerprint(DirectoryRequest body) {
        try {
            byte[] request = receipts.write(body).getBytes(StandardCharsets.UTF_8);
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(request));
        } catch (NoSuchAlgorithmException failure) {
            throw ErrorCode.INTERNAL_ERROR.of("SHA-256 不可用", failure);
        }
    }

    private static String summary(Directory directory) {
        return "version=" + directory.version() + "; " + directory.campuses().stream()
                .map(row -> row.id().value() + "=" + row.name() + "(" + row.enabled() + ")")
                .collect(Collectors.joining(", "));
    }

    public record DirectoryRequest(@NotNull @Min(0) Long expectedVersion,
            @NotBlank @Size(min = 4, max = 200) String reason,
            @NotNull @Size(max = SecondhandCampusService.MAX_CAMPUSES)
            List<@NotNull @Valid CampusRequest> campuses) { }

    public record CampusRequest(PublicId id, @NotBlank @Size(max = SecondhandCampusService.MAX_NAME_LENGTH) String name,
            @NotNull Boolean enabled) { }
}
