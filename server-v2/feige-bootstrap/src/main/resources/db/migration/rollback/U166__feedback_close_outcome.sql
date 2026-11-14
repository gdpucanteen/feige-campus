-- 回滚 V166：feedback_ticket 结单结论列。
ALTER TABLE feedback_ticket DROP COLUMN outcome;
