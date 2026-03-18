package com.secverify.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 核验任务主表
 */
@Data
@TableName("verification_run")
public class VerificationRun {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String name;

    /** uploading/extracting/extracted/ocr_running/ocr_done/matching/completed/failed */
    private String status;

    private String docxOriginalName;
    private String docxStoredPath;
    private Long docxFileSize;

    private String xlsxOriginalName;
    private String xlsxStoredPath;
    private Long xlsxFileSize;

    private Integer totalEvidenceFiles;
    private Integer totalRequirements;
    private Integer passCount;
    private Integer failCount;
    private BigDecimal passRate;
    private String reportPath;

    private LocalDateTime startedAt;
    private LocalDateTime completedAt;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createdAt;

    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updatedAt;
}
