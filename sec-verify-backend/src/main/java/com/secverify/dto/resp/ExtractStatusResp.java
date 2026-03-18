package com.secverify.dto.resp;

import lombok.Data;

@Data
public class ExtractStatusResp {
    private String status;
    private Integer totalFiles;
    private Integer totalSections;
    private String message;
}
