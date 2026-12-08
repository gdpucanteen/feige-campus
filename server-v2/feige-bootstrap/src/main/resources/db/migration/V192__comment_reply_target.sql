-- Historical replies have no unambiguous target.
ALTER TABLE content_comment ADD COLUMN reply_to_comment_id BINARY(16) NULL AFTER reply_to_account_id;
