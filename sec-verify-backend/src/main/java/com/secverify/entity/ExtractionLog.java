package com.secverify.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 提取日志表
 */
@Data
@TableName("extraction_log")
public class ExtractionLog {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long runId;

    /** INFO / SUCCESS / WARN / ERROR */
    private String level;
    private String message;

    /** extract / ocr / match / report */
    private String stage;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createdAt;
}
