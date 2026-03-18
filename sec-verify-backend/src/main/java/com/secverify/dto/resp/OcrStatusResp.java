package com.secverify.dto.resp;

import lombok.Data;

@Data
public class OcrStatusResp {
    private String status;
    private Integer total;
    private Integer completed;
    private Integer failed;
    private Integer skipped;
}
