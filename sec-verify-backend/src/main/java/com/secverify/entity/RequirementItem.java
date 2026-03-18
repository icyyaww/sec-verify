package com.secverify.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 需求清单（解析自 XLSX）
 */
@Data
@TableName("requirement_item")
public class RequirementItem {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long runId;
    private String reqCode;
    private String reqName;
    private String category;
    private String keywords;
    private String regexPattern;
    private Integer timelinessDays;
    private Integer sortOrder;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createdAt;
}
