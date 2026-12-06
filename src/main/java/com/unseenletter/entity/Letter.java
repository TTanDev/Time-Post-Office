package com.unseenletter.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;
import java.time.LocalDateTime;

@Data
@TableName("letters")
public class Letter {
    @TableId(type = IdType.AUTO)
    private Long id;

    private String letterKey;

    private String senderName;

    private String targetEmail;

    private String userEmail;

    private String title;

    private String content;

    private String imageUrl;

    private LocalDateTime scheduledTime;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;

    private Integer status;

    @TableField("is_admin_notified")
    private Integer isAdminNotified;

    @TableField("is_flagged")
    private Integer isFlagged;

    private String auditReason;

    /**
     * Second review status: 0-None, 1-Approved, 2-Rejected
     */
    private Integer secondReviewStatus;

    private LocalDateTime auditTime;

    private LocalDateTime secondReviewTime;

    private LocalDateTime deliveredTime;

    public static final int STATUS_PENDING = 0;
    public static final int STATUS_APPROVED = 1;
    public static final int STATUS_DELIVERED = 2;
    public static final int STATUS_BLOCKED = 3;
    public static final int STATUS_FLAGGED = 4;

    public static final int SECOND_REVIEW_NONE = 0;
    public static final int SECOND_REVIEW_APPROVED = 1;
    public static final int SECOND_REVIEW_REJECTED = 2;
}
