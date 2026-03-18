package com.secverify.service;

import com.secverify.entity.EvidenceChain;
import com.secverify.entity.EvidenceFile;
import com.secverify.entity.MatchResult;
import com.secverify.entity.RequirementItem;

import java.util.List;

/**
 * 匹配判定服务
 */
public interface MatchService {

    /** 异步触发匹配 */
    void triggerMatch(Long runId);

    /** 需求清单 */
    List<RequirementItem> listRequirements(Long runId);

    /** 匹配结果 */
    List<MatchResult> listResults(Long runId);

    /** 证据链 */
    List<EvidenceChain> listChains(Long runId);

    /** 人工修改判定结果 */
    MatchResult updateVerdict(Long runId, Long resultId, String verdict, String reason);

    /** 获取需求项对应章节下的证据文件 */
    List<EvidenceFile> getFilesForRequirement(Long runId, Long requirementId);
}
