package com.secverify.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 章节表
 */
@Data
@TableName("chapter_section")
public class ChapterSection {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long runId;
    private String sectionNumber;
    private String sectionTitle;
    private Integer evidenceCount;
    private Integer sortOrder;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createdAt;
}
