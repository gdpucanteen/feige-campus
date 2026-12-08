CREATE TEMPORARY TABLE agreement_directory_undo_guard (
    has_evidence BOOLEAN NOT NULL CHECK (has_evidence = FALSE)
);
INSERT INTO agreement_directory_undo_guard (has_evidence)
SELECT EXISTS (
    SELECT 1 FROM agreement_document
    WHERE directory_summary <> '' OR directory_category <> '' OR directory_order <> 1000
       OR directory_pinned OR NOT directory_listed
) OR EXISTS (
    SELECT 1 FROM agreement_online_draft
    WHERE directory_summary <> '' OR directory_category <> '' OR directory_order <> 1000
       OR directory_pinned OR NOT directory_listed
) OR EXISTS (
    SELECT 1 FROM agreement_revision
    WHERE directory_summary <> '' OR directory_category <> '' OR directory_order <> 1000
       OR directory_pinned OR NOT directory_listed
);
DROP TEMPORARY TABLE agreement_directory_undo_guard;

ALTER TABLE agreement_revision
    DROP COLUMN directory_summary, DROP COLUMN directory_category, DROP COLUMN directory_order,
    DROP COLUMN directory_pinned, DROP COLUMN directory_listed;
ALTER TABLE agreement_online_draft
    DROP COLUMN directory_summary, DROP COLUMN directory_category, DROP COLUMN directory_order,
    DROP COLUMN directory_pinned, DROP COLUMN directory_listed;
ALTER TABLE agreement_document
    DROP INDEX idx_agreement_directory,
    DROP COLUMN directory_summary, DROP COLUMN directory_category, DROP COLUMN directory_order,
    DROP COLUMN directory_pinned, DROP COLUMN directory_listed;
