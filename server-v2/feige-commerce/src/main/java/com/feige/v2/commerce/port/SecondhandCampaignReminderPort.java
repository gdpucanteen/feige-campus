package com.feige.v2.commerce.port;

import java.time.Instant;

import com.feige.v2.contracts.idempotency.IdempotencyKey;
import com.feige.v2.contracts.tenant.ActiveTenant;

/** Student API boundary for subscribing to a scheduled campus campaign. */
public interface SecondhandCampaignReminderPort {
    State state(ActiveTenant actor, String campaignKey);
    State subscribe(ActiveTenant actor, String campaignKey, IdempotencyKey commandKey);
    State cancel(ActiveTenant actor, String campaignKey, IdempotencyKey commandKey);

    record State(boolean subscribed, boolean canSubscribe, Instant startsAt, Instant endsAt) { }
}
