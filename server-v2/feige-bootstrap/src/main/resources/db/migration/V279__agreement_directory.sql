ALTER TABLE agreement_document
    ADD COLUMN directory_summary VARCHAR(280) NOT NULL DEFAULT '',
    ADD COLUMN directory_category VARCHAR(48) NOT NULL DEFAULT '',
    ADD COLUMN directory_order SMALLINT UNSIGNED NOT NULL DEFAULT 1000,
    ADD COLUMN directory_pinned BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN directory_listed BOOLEAN NOT NULL DEFAULT TRUE,
    ADD KEY idx_agreement_directory (status, directory_listed, directory_pinned DESC, directory_order, doc_key);

ALTER TABLE agreement_online_draft
    ADD COLUMN directory_summary VARCHAR(280) NOT NULL DEFAULT '',
    ADD COLUMN directory_category VARCHAR(48) NOT NULL DEFAULT '',
    ADD COLUMN directory_order SMALLINT UNSIGNED NOT NULL DEFAULT 1000,
    ADD COLUMN directory_pinned BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN directory_listed BOOLEAN NOT NULL DEFAULT TRUE;

ALTER TABLE agreement_revision
    ADD COLUMN directory_summary VARCHAR(280) NOT NULL DEFAULT '',
    ADD COLUMN directory_category VARCHAR(48) NOT NULL DEFAULT '',
    ADD COLUMN directory_order SMALLINT UNSIGNED NOT NULL DEFAULT 1000,
    ADD COLUMN directory_pinned BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN directory_listed BOOLEAN NOT NULL DEFAULT TRUE;
