package com.secverify.service;

import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * SSE 实时推送服务
 */
public interface SseService {

    /** 创建 SSE 连接 */
    SseEmitter subscribe(Long runId);

    /** 发送消息给该 runId 的所有订阅者 */
    void send(Long runId, String level, String message, String stage);
}
