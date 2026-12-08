package com.feige.v2.contracts.access;

import com.feige.v2.contracts.tenant.ActiveTenant;
import com.feige.v2.kernel.id.PublicId;
import java.util.Objects;

/** actor 来自已校验的会话；对象和对方由业务入口解析并校验所有权。 */
public record ActionRequest(ActiveTenant actor, BusinessAction action, PublicId objectId, PublicId peerId) {
    public ActionRequest {
        Objects.requireNonNull(actor);
        Objects.requireNonNull(action);
    }
}
