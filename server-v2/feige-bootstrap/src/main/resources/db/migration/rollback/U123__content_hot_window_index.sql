-- Rollback for V123__content_hot_window_index.sql.
-- Only run on whole-DB rebuild / drill-down re-run.
ALTER TABLE content
    DROP INDEX idx_content_hot_window;
