package com.feige.v2.web.application.admin;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Objects;
import java.util.function.Supplier;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.tx.UnitOfWork;
import com.feige.v2.social.application.SocialCommandContext;
import com.feige.v2.social.port.IdempotentCommandRepository;
import org.springframework.stereotype.Component;

/** 管理端互动命令的幂等回执与事务执行器；REST 控制器只委托命令执行。 */
@Component
public final class AdminEngagementCommandExecutor {
    private static final tools.jackson.databind.json.JsonMapper RECEIPTS =
            tools.jackson.databind.json.JsonMapper.builder().build();

    private final UnitOfWork unitOfWork;
    private final IdempotentCommandRepository idempotency;

    public AdminEngagementCommandExecutor(UnitOfWork unitOfWork, IdempotentCommandRepository idempotency) {
        this.unitOfWork = Objects.requireNonNull(unitOfWork, "unitOfWork");
        this.idempotency = Objects.requireNonNull(idempotency, "idempotency");
    }

    /** 状态、完整首次回执与审计同事务；同键换体拒绝，重放不再读可变数据或重复写审计。 */
    public <T> T execute(SocialCommandContext context, String operation, Object body,
            Class<T> resultType, Supplier<T> work) {
        String action = "admin-engagement:" + context.tenantId() + ':' + operation;
        String key = context.scopedKey(action);
        String fingerprint = action + ':' + digest(RECEIPTS.writeValueAsString(body));
        return unitOfWork.inTransaction(() -> {
            var state = idempotency.start(key, context.actorId(), fingerprint);
            idempotency.requireProceed(state);
            if (state == IdempotentCommandRepository.State.REPLAY) {
                String snapshot = idempotency.existingResult(key)
                        .orElseThrow(() -> ErrorCode.INTERNAL_ERROR.of("管理命令缺少首次回执"));
                return RECEIPTS.readValue(snapshot, resultType);
            }
            try {
                T result = work.get();
                idempotency.complete(key, RECEIPTS.writeValueAsString(result));
                return result;
            } catch (RuntimeException failure) {
                idempotency.abandon(key);
                throw failure;
            }
        });
    }

    private static String digest(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
