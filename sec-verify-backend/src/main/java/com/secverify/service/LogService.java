package com.secverify.service;

import com.secverify.entity.ExtractionLog;

import java.util.List;

/**
 * 日志服务接口：支持写入和 SSE 推送
 */
public interface LogService {

    /** 写入日志到数据库并推送 SSE */
    void log(Long runId, String level, String message, String stage);

    void info(Long runId, String stage, String message);

    void success(Long runId, String stage, String message);

    void warn(Long runId, String stage, String message);

    void error(Long runId, String stage, String message);

    /** 获取指定任务的所有日志 */
    List<ExtractionLog> listByRunId(Long runId);
}
