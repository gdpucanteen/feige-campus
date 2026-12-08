package com.feige.v2.commerce.application;

import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.feige.v2.commerce.domain.policy.SecondhandHomeDisplay;
import com.feige.v2.commerce.domain.trade.SecondhandListing;
import com.feige.v2.commerce.port.SecondhandListingRepository;
import com.feige.v2.commerce.port.SecondhandListingRepository.HomeCandidate;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.kernel.id.PublicId;
import com.feige.v2.kernel.pagination.CursorCodec;
import com.feige.v2.kernel.pagination.CursorPage;

/** Composes a bounded home prefix and resumes the ordinary feed by listing ID. */
final class SecondhandHomeFeed {
    private static final int CANDIDATE_LIMIT = 200;
    private static final String CURSOR_TYPE = "sh-home";

    enum Placement { FEATURED, FILL, ORDINARY }

    private record Continuation(PublicId anchor, int prefixOffset, PublicId after, String fingerprint) {}

    private final SecondhandListingRepository listings;
    private final CursorCodec cursors;

    SecondhandHomeFeed(SecondhandListingRepository listings, CursorCodec cursors) {
        this.listings = listings;
        this.cursors = cursors;
    }

    SecondhandListingApplicationService.HomePage page(long tenant, SecondhandHomeDisplay display,
            String token, int limit, Instant now) {
        Continuation resume = token == null ? null : decode(tenant, token, now);
        int latestLimit = display.sellerCap() > 0 || display.fillFeatured() ? CANDIDATE_LIMIT : 1;
        var latest = listings.homeCandidates(tenant, resume == null ? null : resume.anchor(), false, latestLimit);
        if (latest.isEmpty() && resume == null) {
            return new SecondhandListingApplicationService.HomePage(CursorPage.empty(), Map.of());
        }
        PublicId anchor = resume == null ? latest.getFirst().listingId() : resume.anchor();
        int cappedWindow = display.sellerCap() > 0 ? display.sellerWindow() : 0;
        var prefix = new LinkedHashMap<PublicId, Placement>();
        var sellerCounts = new HashMap<PublicId, Integer>();
        if (display.featuredCount() > 0) {
            var curated = listings.homeCandidates(tenant, anchor, true, CANDIDATE_LIMIT);
            select(curated, prefix, sellerCounts, display.featuredCount(), cappedWindow, display.sellerCap(), Placement.FEATURED);
            if (display.fillFeatured()) {
                select(latest, prefix, sellerCounts, display.featuredCount(), cappedWindow, display.sellerCap(), Placement.FILL);
            }
        }
        select(latest, prefix, sellerCounts, cappedWindow, cappedWindow, display.sellerCap(), Placement.ORDINARY);
        List<PublicId> prefixIds = List.copyOf(prefix.keySet());
        String fingerprint = RequestFingerprint.of(display.toString(),
                prefix.entrySet().stream().map(entry -> entry.getKey().value() + "/" + entry.getValue().name()).toList());
        if (resume != null && !fingerprint.equals(resume.fingerprint())) throw changed();
        int start = resume == null ? 0 : resume.prefixOffset();
        int end = Math.min(prefixIds.size(), start + limit);
        List<PublicId> selected = prefixIds.subList(start, end);
        var currentPrefix = selected.isEmpty() ? List.<SecondhandListing>of() : listings.homeListings(tenant, selected);
        if (currentPrefix.size() != selected.size()) throw changed();
        var items = new java.util.ArrayList<>(currentPrefix);
        var badges = new HashMap<PublicId, String>();
        for (PublicId id : selected) {
            if (prefix.get(id) != Placement.ORDINARY) badges.put(id, prefix.get(id).name());
        }
        PublicId after = resume == null ? null : resume.after();
        if (end < prefixIds.size()) {
            return result(tenant, now, anchor, end, after, fingerprint, items, badges, true);
        }
        // A scarce capped section may end early. Deferred goods remain accessible on the next page.
        boolean endCappedSection = !selected.isEmpty() && prefixIds.size() < cappedWindow;
        int remaining = limit - items.size();
        var regular = listings.homeRemainder(tenant, anchor, prefixIds, after,
                endCappedSection ? 1 : Math.max(1, remaining));
        if (remaining == 0 || endCappedSection) {
            return result(tenant, now, anchor, end, after, fingerprint, items, badges, !regular.items().isEmpty());
        }
        items.addAll(regular.items());
        var next = regular.hasMore() ? PublicId.parse(regular.nextCursor()) : null;
        return result(tenant, now, anchor, end, next, fingerprint, items, badges, regular.hasMore());
    }

    private static void select(List<HomeCandidate> candidates, Map<PublicId, Placement> prefix,
                               Map<PublicId, Integer> counts, int max, int cappedWindow, int cap, Placement placement) {
        for (HomeCandidate candidate : candidates) {
            if (prefix.size() >= max) return;
            if (prefix.containsKey(candidate.listingId())) continue;
            int count = counts.getOrDefault(candidate.sellerId(), 0);
            if (prefix.size() < cappedWindow && count >= cap) continue;
            prefix.put(candidate.listingId(), placement);
            counts.put(candidate.sellerId(), count + 1);
        }
    }

    private SecondhandListingApplicationService.HomePage result(long tenant, Instant now, PublicId anchor, int offset,
            PublicId after, String fingerprint, List<SecondhandListing> items, Map<PublicId, String> badges, boolean more) {
        String next = more ? cursors.encode(CURSOR_TYPE + "|" + tenant + "|" + anchor.value() + "|" + offset + "|"
                + (after == null ? "-" : after.value()) + "|" + fingerprint, now) : null;
        return new SecondhandListingApplicationService.HomePage(new CursorPage<>(items, next, more), badges);
    }

    private Continuation decode(long tenant, String token, Instant now) {
        try {
            if (token.length() > 512) throw new IllegalArgumentException("游标过长");
            var parts = cursors.decode(token, now).split("\\|", -1);
            if (parts.length != 6 || !CURSOR_TYPE.equals(parts[0]) || !Long.toString(tenant).equals(parts[1])) {
                throw new IllegalArgumentException("推荐游标作用域不匹配");
            }
            return new Continuation(PublicId.parse(parts[2]), Integer.parseInt(parts[3]),
                    "-".equals(parts[4]) ? null : PublicId.parse(parts[4]), parts[5]);
        } catch (IllegalStateException expired) {
            throw changed();
        } catch (IllegalArgumentException malformed) {
            throw ErrorCode.VALIDATION_FAILED.of("首页推荐游标无效", malformed);
        }
    }

    static RuntimeException changed() {
        return ErrorCode.OPTIMISTIC_LOCK_CONFLICT.of("推荐商品已更新，请刷新列表");
    }
}
