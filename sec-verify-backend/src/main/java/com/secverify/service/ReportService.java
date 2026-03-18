package com.secverify.service;

/**
 * 报告生成服务
 */
public interface ReportService {

    /** 生成 Markdown 报告 */
    String generate(Long runId);

    /** 获取报告路径 */
    String getReportPath(Long runId);
}
