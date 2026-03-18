package com.secverify.dto.resp;

import com.secverify.entity.VerificationRun;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 任务详情响应
 */
@Data
public class RunDetailResp {
    private Long id;
    private String name;
    private String status;
    private String docxOriginalName;
    private Long docxFileSize;
    private String xlsxOriginalName;
    private Long xlsxFileSize;
    private Integer totalEvidenceFiles;
    private Integer totalRequirements;
    private Integer passCount;
    private Integer failCount;
    private BigDecimal passRate;
    private LocalDateTime startedAt;
    private LocalDateTime completedAt;
    private LocalDateTime createdAt;

    public static RunDetailResp from(VerificationRun run) {
        RunDetailResp resp = new RunDetailResp();
        resp.setId(run.getId());
        resp.setName(run.getName());
        resp.setStatus(run.getStatus());
        resp.setDocxOriginalName(run.getDocxOriginalName());
        resp.setDocxFileSize(run.getDocxFileSize());
        resp.setXlsxOriginalName(run.getXlsxOriginalName());
        resp.setXlsxFileSize(run.getXlsxFileSize());
        resp.setTotalEvidenceFiles(run.getTotalEvidenceFiles());
        resp.setTotalRequirements(run.getTotalRequirements());
        resp.setPassCount(run.getPassCount());
        resp.setFailCount(run.getFailCount());
        resp.setPassRate(run.getPassRate());
        resp.setStartedAt(run.getStartedAt());
        resp.setCompletedAt(run.getCompletedAt());
        resp.setCreatedAt(run.getCreatedAt());
        return resp;
    }
}
