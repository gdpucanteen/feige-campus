-- Rollback for V155__activity_location.sql
-- 逆向顺序：先摘列，再确认 activity 主表仍在（本迁移不建表，只加一列）。
ALTER TABLE activity DROP COLUMN location;
