package com.secverify.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 证据链表
 */
@Data
@TableName("evidence_chain")
public class EvidenceChain {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long matchResultId;
    private Long evidenceFileId;
    private Long ocrResultId;

    /** keyword / regex / timeliness / section_match */
    private String hitType;
    private String hitDetail;
    private BigDecimal confidence;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createdAt;
}
