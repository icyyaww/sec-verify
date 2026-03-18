package com.secverify.entity;

import com.baomidou.mybatisplus.annotation.*;
import com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Map;

/**
 * OCR 识别结果表
 */
@Data
@TableName(value = "ocr_result", autoResultMap = true)
public class OcrResult {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long evidenceFileId;
    private Long runId;
    private String ocrText;
    private BigDecimal confidence;
    private String ocrEngine;
    private Long processingTimeMs;

    /** pending / processing / done / failed / skipped */
    private String status;
    private String skipReason;

    @TableField(typeHandler = JacksonTypeHandler.class)
    private Map<String, Object> detailJson;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createdAt;
}
