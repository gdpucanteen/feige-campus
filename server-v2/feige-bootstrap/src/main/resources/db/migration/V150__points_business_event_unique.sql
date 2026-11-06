-- GR-02/V-01（积分业务事件幂等，2026-11-07）：user_points_log 增业务事件唯一键。
-- 同一 (reason, ref_type) 的正分流水只允许一行——事件重放/双写在库层被拒，第一笔生效。
-- business_event = reason + ':' + ref_type，仅业务事实行填（ref_type 含 ':'，由仓储层在
-- delta>0 且 refType 含 ':' 时组装）；签到/任务/管理调整/OFFSET 对冲行保持 NULL，不受此键约束。
ALTER TABLE user_points_log
    ADD COLUMN business_event VARCHAR(200) NULL
        COMMENT '业务事件键（V-01）：reason:ref_type，正分业务事实行专用；NULL=非幂等行（签到/任务/OFFSET 对冲等）',
    ADD UNIQUE KEY uk_points_business_event (business_event);

-- 存量回填：ref_type 含 ':' 的历史正分行业务事件键（幂等从库层此刻起生效）。
UPDATE user_points_log
SET business_event = CONCAT(reason, ':', ref_type)
WHERE delta > 0 AND ref_type IS NOT NULL AND ref_type LIKE '%:%';
