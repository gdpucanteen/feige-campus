CREATE TEMPORARY TABLE agreement_replacement_undo_guard (
    has_evidence BOOLEAN NOT NULL CHECK (has_evidence = FALSE)
);
INSERT INTO agreement_replacement_undo_guard (has_evidence)
SELECT EXISTS(SELECT 1 FROM agreement_document WHERE replacement_doc_key IS NOT NULL);
DROP TEMPORARY TABLE agreement_replacement_undo_guard;

ALTER TABLE agreement_document
    DROP FOREIGN KEY fk_agreement_document_replacement,
    DROP CHECK ck_agreement_document_replacement,
    DROP COLUMN replacement_doc_key;
