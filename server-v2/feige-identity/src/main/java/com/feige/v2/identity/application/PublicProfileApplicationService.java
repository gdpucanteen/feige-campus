package com.feige.v2.identity.application;

import com.feige.v2.contracts.access.ActionDecisionPort;
import com.feige.v2.contracts.access.BusinessAction;
import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.identity.domain.Account;
import com.feige.v2.identity.domain.AccountStatus;
import com.feige.v2.identity.port.AccountRepository;
import com.feige.v2.identity.port.IdempotentRequestLog;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.time.TimeProvider;
import com.feige.v2.kernel.tx.UnitOfWork;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.Objects;

/** 本人公开名片编辑。当前身份模型只支持公开展示名，学校及认证字段不进入命令。 */
public final class PublicProfileApplicationService {
    private static final int DISPLAY_NAME_MAX_CODE_POINTS = 32;

    private final AccountRepository accounts;
    private final IdempotentRequestLog idempotency;
    private final ActionDecisionPort actions;
    private final TimeProvider time;
    private final UnitOfWork unitOfWork;

    public PublicProfileApplicationService(AccountRepository accounts, IdempotentRequestLog idempotency,
                                           ActionDecisionPort actions, TimeProvider time, UnitOfWork unitOfWork) {
        this.accounts = Objects.requireNonNull(accounts, "accounts");
        this.idempotency = Objects.requireNonNull(idempotency, "idempotency");
        this.actions = Objects.requireNonNull(actions, "actions");
        this.time = Objects.requireNonNull(time, "time");
        this.unitOfWork = Objects.requireNonNull(unitOfWork, "unitOfWork");
    }

    public record Update(String displayName, long expectedVersion, IdempotencyKey idempotencyKey) {
        public Update {
            Objects.requireNonNull(idempotencyKey, "idempotencyKey");
        }
    }

    public record PublicProfile(PublicId userId, String displayName, long version) {
    }

    public PublicProfile current(ActiveTenant actor) {
        Account account = requireOwnerAccount(actor);
        return new PublicProfile(account.accountId(), account.displayName(), account.version());
    }

    public PublicProfile update(ActiveTenant actor, Update command) {
        Objects.requireNonNull(command, "command");
        String displayName = normalizedName(command.displayName());
        if (command.expectedVersion() < 1) {
            throw ErrorCode.VALIDATION_FAILED.of("资料版本必须为正数");
        }
        Account account = requireOwnerAccount(actor);
        String scopedKey = command.idempotencyKey().scopedTo(actor.actorId(), BusinessAction.PROFILE_PUBLIC_EDIT.key);
        String fingerprint = fingerprint(displayName, command.expectedVersion());
        var recorded = idempotency.find(scopedKey).orElse(null);
        if (recorded != null) {
            requireSameFingerprint(recorded, fingerprint);
            return decode(recorded.resultRef(), account.accountId());
        }

        actions.require(actor, null, null, BusinessAction.PROFILE_PUBLIC_EDIT);
        if (account.status() != AccountStatus.ACTIVE) {
            throw ErrorCode.ACCESS_DENIED.of("当前账号不能编辑公开资料");
        }
        if (account.version() != command.expectedVersion()) {
            throw ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("公开资料已更新，请重新载入后再保存");
        }
        if (!idempotency.tryReserve(scopedKey, fingerprint, time.now())) {
            var concurrent = idempotency.find(scopedKey).orElse(null);
            if (concurrent == null) throw ErrorCode.CONFLICT.of("公开资料更新仍在处理中，请以同一键重试");
            requireSameFingerprint(concurrent, fingerprint);
            return decode(concurrent.resultRef(), account.accountId());
        }
        try {
            return unitOfWork.inTransaction(() -> {
                Account renamed = account.rename(displayName, time.now());
                Account saved = accounts.update(renamed, command.expectedVersion());
                String resultRef = encode(saved.displayName(), saved.version());
                idempotency.complete(scopedKey, fingerprint, resultRef, time.now());
                return new PublicProfile(saved.accountId(), saved.displayName(), saved.version());
            });
        } catch (RuntimeException failure) {
            idempotency.abandon(scopedKey);
            throw failure;
        }
    }

    private Account requireOwnerAccount(ActiveTenant actor) {
        Objects.requireNonNull(actor, "actor");
        if (actor.actorId() == null) throw ErrorCode.ACCESS_DENIED.of("需要本人账号身份");
        Account account = accounts.findById(actor.actorId())
                .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("账号不存在"));
        actor.requireSameTenant(account.tenantId());
        return account;
    }

    private static String normalizedName(String value) {
        if (value == null) throw ErrorCode.VALIDATION_FAILED.of("公开昵称不能为空");
        String normalized = value.strip();
        int length = normalized.codePointCount(0, normalized.length());
        if (length < 1 || length > DISPLAY_NAME_MAX_CODE_POINTS) {
            throw ErrorCode.VALIDATION_FAILED.of("公开昵称长度必须为 1 到 32 个字符");
        }
        return normalized;
    }

    private static String fingerprint(String displayName, long expectedVersion) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest((expectedVersion + "\n" + displayName).getBytes(StandardCharsets.UTF_8));
            return java.util.HexFormat.of().formatHex(digest);
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static void requireSameFingerprint(IdempotentRequestLog.RecordedResult result, String fingerprint) {
        if (!result.requestFingerprint().equals(fingerprint)) {
            throw ErrorCode.IDEMPOTENT_KEY_REUSED.of("公开资料更新幂等键已用于其他请求");
        }
    }

    private static String encode(String displayName, long version) {
        return version + ":" + Base64.getUrlEncoder().withoutPadding()
                .encodeToString(displayName.getBytes(StandardCharsets.UTF_8));
    }

    private static PublicProfile decode(String resultRef, PublicId accountId) {
        try {
            int separator = resultRef.indexOf(':');
            long version = Long.parseLong(resultRef.substring(0, separator));
            String name = new String(Base64.getUrlDecoder().decode(resultRef.substring(separator + 1)),
                    StandardCharsets.UTF_8);
            return new PublicProfile(accountId, name, version);
        } catch (RuntimeException invalid) {
            throw ErrorCode.CONFLICT.of("公开资料更新回执格式无效");
        }
    }
}
