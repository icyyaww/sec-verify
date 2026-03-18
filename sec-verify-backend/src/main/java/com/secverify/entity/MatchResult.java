package com.secverify.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 匹配判定结果表
 */
@Data
@TableName("match_result")
public class MatchResult {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long runId;
    private Long requirementId;
    private Boolean keywordHit;
    private Boolean regexHit;
    private Boolean timelinessHit;

    /** PASS / FAIL */
    private String verdict;
    private String missReason;
    private Integer matchedEvidenceCount;

    /** 人工覆盖判定: PASS / FAIL / null(未人工修改) */
    private String manualVerdict;
    /** 人工修改原因 */
    private String manualReason;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createdAt;
}
