package com.feige.service.domain.content.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import lombok.experimental.Accessors;

import java.io.Serializable;
import java.time.LocalDateTime;

/**
 * P1-8: 收藏夹内容关联
 */
@Data
@Accessors(chain = true)
@TableName("bbs_collect_folder_item")
public class CollectFolderItem implements Serializable {

    @TableId(value = "id", type = IdType.ASSIGN_UUID)
    private String id;

    @TableField("folder_id")
    private String folderId;

    @TableField("user_id")
    private String userId;

    @TableField("content_id")
    private String contentId;

    @TableField(value = "create_time", fill = FieldFill.INSERT)
    private LocalDateTime createTime;
}
