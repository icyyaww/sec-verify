package com.secverify.service;

import com.secverify.dto.resp.ExtractStatusResp;
import com.secverify.dto.resp.SectionDetailResp;
import com.secverify.entity.ChapterSection;
import com.secverify.entity.EvidenceFile;

import java.util.List;

/**
 * DOCX 证据提取服务
 */
public interface ExtractService {

    /** 异步触发提取 */
    void triggerExtract(Long runId);

    /** 获取提取进度 */
    ExtractStatusResp getStatus(Long runId);

    /** 获取章节列表（含实际文件数） */
    List<ChapterSection> listSections(Long runId);

    /** 获取章节下文件 */
    List<EvidenceFile> listFilesBySection(Long runId, Long sectionId);

    /** 获取章节详情：文件层级结构（压缩包→子文件） */
    SectionDetailResp getSectionDetail(Long runId, Long sectionId);

    /** 获取全部章节的详情列表 */
    List<SectionDetailResp> getAllSectionDetails(Long runId);

    /** 获取全部文件（可按类型筛选） */
    List<EvidenceFile> listFiles(Long runId, String type, String ext);

    /** 重新解压压缩包（清除旧数据后重跑） */
    void reExtractArchives(Long runId);
}
