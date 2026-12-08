package com.feige.v2.platform.operation;

import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.error.V2Exception;
import java.util.Optional;

/** A formerly public article is now offline. Only a currently published replacement may be exposed. */
public final class AgreementWithdrawn extends V2Exception {
    private final Optional<Replacement> replacement;

    public AgreementWithdrawn(Optional<Replacement> replacement) {
        super(ErrorCode.RESOURCE_NOT_FOUND, "该规则已下线");
        this.replacement = replacement;
    }

    public Optional<Replacement> replacement() {
        return replacement;
    }

    public record Replacement(String docKey, String title) { }
}
