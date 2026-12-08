ALTER TABLE secondhand_order_arbitration ADD COLUMN has_open_case BOOLEAN NULL, ADD COLUMN open_case_document_sha256 BINARY(32) NULL;
