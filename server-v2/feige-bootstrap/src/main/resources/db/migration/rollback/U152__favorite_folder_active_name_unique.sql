-- U152：回滚 V152（删除收藏夹 ACTIVE 同名唯一键）
ALTER TABLE favorite_folder
    DROP KEY uk_folder_active_name;
