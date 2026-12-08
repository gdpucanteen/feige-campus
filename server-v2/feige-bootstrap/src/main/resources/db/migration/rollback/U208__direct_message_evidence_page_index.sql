ALTER TABLE direct_message
    DROP KEY idx_message_evidence_page,
    ALGORITHM=INPLACE, LOCK=NONE;
