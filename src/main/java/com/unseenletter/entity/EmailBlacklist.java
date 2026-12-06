package com.unseenletter.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import java.time.LocalDateTime;

@Data
@TableName("email_blacklist")
public class EmailBlacklist {
    @TableId(type = IdType.AUTO)
    private Long id;

    private String emailPattern;

    private String reason;

    private Integer isActive;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;
}
