package com.feige.v2.commerce.port;

import java.util.List;

import com.feige.v2.commerce.domain.errand.ErrandRiderInviteEvent;
import com.feige.v2.kernel.id.PublicId;

/** 邀约历史写入只追加，不能通过本端口更新或删除。 */
public interface ErrandRiderInviteEventRepository {

    void append(ErrandRiderInviteEvent event);

    List<ErrandRiderInviteEvent> listByInvite(long tenantId, PublicId inviteId);
}
