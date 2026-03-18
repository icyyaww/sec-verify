package com.secverify.controller;

import com.secverify.dto.R;
import com.secverify.entity.EvidenceChain;
import com.secverify.entity.EvidenceFile;
import com.secverify.entity.MatchResult;
import com.secverify.entity.RequirementItem;
import com.secverify.service.MatchService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/runs/{runId}")
@RequiredArgsConstructor
public class MatchController {

    private final MatchService matchService;

    /** 触发匹配（异步） */
    @PostMapping("/match")
    public R<Void> triggerMatch(@PathVariable Long runId) {
        matchService.triggerMatch(runId);
        return R.ok();
    }

    /** 需求清单 */
    @GetMapping("/requirements")
    public R<List<RequirementItem>> requirements(@PathVariable Long runId) {
        return R.ok(matchService.listRequirements(runId));
    }

    /** 匹配结果 */
    @GetMapping("/match/results")
    public R<List<MatchResult>> matchResults(@PathVariable Long runId) {
        return R.ok(matchService.listResults(runId));
    }

    /** 证据链 */
    @GetMapping("/chains")
    public R<List<EvidenceChain>> chains(@PathVariable Long runId) {
        return R.ok(matchService.listChains(runId));
    }

    /** 人工修改判定结果 */
    @PutMapping("/match/results/{resultId}")
    public R<MatchResult> updateVerdict(
            @PathVariable Long runId,
            @PathVariable Long resultId,
            @RequestBody Map<String, String> body) {
        String verdict = body.get("verdict");
        String reason = body.get("reason");
        if (verdict == null || (!verdict.equals("PASS") && !verdict.equals("FAIL"))) {
            return R.fail("verdict 必须为 PASS 或 FAIL");
        }
        return R.ok(matchService.updateVerdict(runId, resultId, verdict, reason));
    }

    /** 需求项对应的章节证据文件 */
    @GetMapping("/match/results/{resultId}/files")
    public R<List<EvidenceFile>> filesForResult(
            @PathVariable Long runId,
            @PathVariable Long resultId) {
        // 通过 resultId 找到 requirementId
        List<MatchResult> results = matchService.listResults(runId);
        MatchResult target = results.stream()
                .filter(r -> r.getId().equals(resultId))
                .findFirst().orElse(null);
        if (target == null) {
            return R.ok(List.of());
        }
        return R.ok(matchService.getFilesForRequirement(runId, target.getRequirementId()));
    }
}
