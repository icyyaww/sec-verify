package com.secverify.entity;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 证据文件表
 */
@Data
@TableName("evidence_file")
public class EvidenceFile {

    @TableId(type = IdType.AUTO)
    private Long id;

    private Long runId;
    private Long sectionId;
    private Integer seq;

    /** image / table / archive / embedded */
    private String fileType;
    private String sourceMethod;
    private String originalRid;
    private String originalTarget;
    private String storedPath;
    private String fileName;
    private String fileExtension;
    private Long fileSize;
    private Boolean containsRar;

    /** 父文件ID，标识从哪个压缩包解压出来 */
    private Long parentFileId;

    /** ok / missing / error / skip */
    private String extractStatus;
    private String extractNote;

    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createdAt;
}
