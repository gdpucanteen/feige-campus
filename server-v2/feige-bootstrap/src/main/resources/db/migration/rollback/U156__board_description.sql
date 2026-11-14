-- Rollback for V156__board_description.sql
-- 逆向顺序：先摘列，再确认 board 主表仍在（本迁移不建表，只加一列）。
ALTER TABLE board DROP COLUMN description;
