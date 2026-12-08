ALTER TABLE agreement_document
    ADD COLUMN replacement_doc_key VARCHAR(64) NULL,
    ADD CONSTRAINT fk_agreement_document_replacement
        FOREIGN KEY (replacement_doc_key) REFERENCES agreement_document (doc_key),
    ADD CONSTRAINT ck_agreement_document_replacement CHECK (
        replacement_doc_key IS NULL OR (status = 'OFFLINE' AND replacement_doc_key <> doc_key)
    );
