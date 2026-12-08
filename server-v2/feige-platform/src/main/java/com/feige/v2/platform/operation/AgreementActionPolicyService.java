package com.feige.v2.platform.operation;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.time.TimeProvider;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/** Validates operator-selected applicable terms and their consent mode for a business action. */
public class AgreementActionPolicyService {

    private final AgreementActionPolicyStore store;
    private final AgreementService agreements;
    private final TimeProvider time;

    public AgreementActionPolicyService(AgreementActionPolicyStore store, AgreementService agreements,
                                        TimeProvider time) {
        this.store = Objects.requireNonNull(store, "store");
        this.agreements = Objects.requireNonNull(agreements, "agreements");
        this.time = Objects.requireNonNull(time, "time");
    }

    public AgreementActionPolicy get(String actionKey) {
        requireActionKey(actionKey);
        return store.find(actionKey).orElseGet(() -> new AgreementActionPolicy(actionKey, 0, List.of(), null, null));
    }

    public AgreementActionPolicy replace(String actionKey, long expectedRevision,
                                         List<AgreementActionPolicy.Clause> clauses, String updatedBy) {
        requireActionKey(actionKey);
        if (expectedRevision < 0) throw ErrorCode.VALIDATION_FAILED.of("editRevision 不能为负数");
        if (updatedBy == null || updatedBy.isBlank()) throw ErrorCode.VALIDATION_FAILED.of("updatedBy 不能为空");
        List<AgreementActionPolicy.Clause> normalized = List.copyOf(Objects.requireNonNull(clauses, "clauses"));
        if ((normalized.isEmpty() && AgreementActionPolicy.SECONDHAND_ORDER_CREATE.equals(actionKey))
                || normalized.size() > 20) {
            throw ErrorCode.VALIDATION_FAILED.of("请选择 1 至 20 篇适用规则");
        }
        Set<String> docKeys = new HashSet<>();
        for (AgreementActionPolicy.Clause clause : normalized) {
            if (!docKeys.add(clause.docKey())) throw ErrorCode.VALIDATION_FAILED.of("适用规则不能重复");
            agreements.findPublishedSummary(clause.docKey())
                    .orElseThrow(() -> ErrorCode.RESOURCE_NOT_FOUND.of("适用规则不存在或尚未发布"));
        }
        Instant now = time.now();
        if (!store.replace(actionKey, expectedRevision, normalized, updatedBy, now)) {
            throw ErrorCode.CONFLICT.of("适用条款配置已更新，请刷新后重试");
        }
        return store.find(actionKey)
                .orElseThrow(() -> ErrorCode.INTERNAL_ERROR.of("适用条款保存后无法回读"));
    }

    private static void requireActionKey(String actionKey) {
        if (!AgreementActionPolicy.SECONDHAND_ORDER_CREATE.equals(actionKey)
                && !AgreementActionPolicy.SECONDHAND_LISTING_PUBLISH.equals(actionKey)) {
            throw ErrorCode.VALIDATION_FAILED.of("业务动作标识非法");
        }
    }
}
