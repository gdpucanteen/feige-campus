package com.feige.service.domain.ai.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import lombok.experimental.Accessors;
import java.io.Serializable;
import java.time.LocalDateTime;

@Data @Accessors(chain = true) @TableName("bbs_examine_question")
public class ExamineQuestion implements Serializable {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long schoolId;
    private String question;
    private String options;
    private String correctAnswer;
    private Integer isActive;
    @TableField(value = "create_time", fill = FieldFill.INSERT)
    private LocalDateTime createTime;
}
