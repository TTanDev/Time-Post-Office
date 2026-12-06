package com.unseenletter.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import java.time.LocalDateTime;

@Data
@TableName("admin_operation_log")
public class AdminOperationLog {
    @TableId(type = IdType.AUTO)
    private Long id;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime operationTime;

    private String operationType;

    private String operator;

    private Long targetId;

    private String resourceType;

    private String resourceKey;

    private String detail;

    private String result;

    private String ip;
}
