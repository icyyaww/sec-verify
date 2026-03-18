package com.secverify.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.secverify.entity.ExtractionLog;
import com.secverify.mapper.ExtractionLogMapper;
import com.secverify.service.LogService;
import com.secverify.service.SseService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;

@Slf4j
@Service
@RequiredArgsConstructor
public class LogServiceImpl implements LogService {

    private final ExtractionLogMapper logMapper;
    private final SseService sseService;

    @Override
    public void log(Long runId, String level, String message, String stage) {
        ExtractionLog entry = new ExtractionLog();
        entry.setRunId(runId);
        entry.setLevel(level);
        entry.setMessage(message);
        entry.setStage(stage);
        logMapper.insert(entry);

        // SSE 推送
        sseService.send(runId, level, message, stage);
        log.debug("[{}] [{}] {}: {}", runId, stage, level, message);
    }

    @Override
    public void info(Long runId, String stage, String message) {
        log(runId, "INFO", message, stage);
    }

    @Override
    public void success(Long runId, String stage, String message) {
        log(runId, "SUCCESS", message, stage);
    }

    @Override
    public void warn(Long runId, String stage, String message) {
        log(runId, "WARN", message, stage);
    }

    @Override
    public void error(Long runId, String stage, String message) {
        log(runId, "ERROR", message, stage);
    }

    @Override
    public List<ExtractionLog> listByRunId(Long runId) {
        return logMapper.selectList(
                new LambdaQueryWrapper<ExtractionLog>()
                        .eq(ExtractionLog::getRunId, runId)
                        .orderByAsc(ExtractionLog::getCreatedAt)
        );
    }
}
