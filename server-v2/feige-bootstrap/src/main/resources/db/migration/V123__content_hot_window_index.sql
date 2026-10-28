-- =====================================================================================
-- V123: HOT feed 14-day window index on content (perf audit 2026-10-28).
--
-- Target query: JooqContentRepository.hotList(), exposed as GET /api/v2/feed?tab=HOT.
--   WHERE tenant_id = :tenant
--     AND state     = 'PUBLISHED'
--     AND published_at >= (UTC_TIMESTAMP() - INTERVAL 14 DAY)
--   ORDER BY ( <3 correlated COUNT subqueries> ) DESC, id DESC
--   LIMIT :limit+1
--
-- Existing index: idx_content_tenant_state(tenant_id, state, id).
--   It narrows tenant_id + state, but ORDER BY score does NOT match that index's id order, so the
--   optimizer cannot use it for the sort and must compute the hot score for EVERY published row of
--   the tenant before filesorting. The 14-day published_at bound only acts as a residual filter on
--   that full set. As a campus accumulates months of posts, the rows walked far exceed the small
--   14-day window this tab actually ranks.
--
-- New index: (tenant_id, state, published_at).
--   Lets the optimizer range-scan exactly the 14-day candidate window before the per-row score
--   computation and filesort. The default RECOMMEND/FOLLOWING feed still uses
--   idx_content_tenant_state(tenant_id, state, id) for its (pinned, id) keyset, so this is purely
--   additive for HOT and does not change any read/write semantics.
--
-- Add-index-only change: no new table, no new column, no column type change, so schema_catalog needs
-- no new registration (same V21 convention as V42 / V51 / V79).
-- Rollback: rollback/U123__content_hot_window_index.sql.
-- =====================================================================================

ALTER TABLE content
    ADD INDEX idx_content_hot_window (tenant_id, state, published_at);
