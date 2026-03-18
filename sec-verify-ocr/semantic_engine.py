"""
语义匹配引擎 — 用中文句向量模型计算 OCR 文本与检查点的语义相似度
模型: shibing624/text2vec-base-chinese (基于 BERT, ~400MB)
"""
import re
from typing import Dict, List, Optional, Tuple

import numpy as np

_model = None


def get_model():
    """懒加载句向量模型"""
    global _model
    if _model is None:
        from sentence_transformers import SentenceTransformer
        _model = SentenceTransformer("shibing624/text2vec-base-chinese")
    return _model


def split_checkpoint_lines(checkpoint_text: str) -> List[str]:
    """
    将具体检查点拆分为独立的检查条目
    例如:
      "综资：导出时间为3个月内材料，全量IP\n椒图：导出时间为3个月内材料"
    → ["导出时间为3个月内材料，全量IP", "导出时间为3个月内材料"]
    """
    lines = re.split(r'[\n\r]+', checkpoint_text.strip())
    items = []
    for line in lines:
        line = line.strip()
        if not line:
            continue
        # 去掉前缀标识（如 "综资：" "椒图：" "①" "②"）
        cleaned = re.sub(r'^[①②③④⑤⑥⑦⑧⑨⑩\d]+[.、)）]\s*', '', line)
        cleaned = re.sub(r'^[^\u4e00-\u9fff]*[：:]\s*', '', cleaned)
        if not cleaned:
            cleaned = line
        if len(cleaned) >= 4:  # 太短的条目没有语义价值
            items.append(cleaned)
    return items if items else [checkpoint_text.strip()]


def split_ocr_into_segments(ocr_text: str, max_len: int = 200) -> List[str]:
    """
    将长 OCR 文本按段落拆分为适合编码的片段
    避免超过模型最大长度，同时保留上下文完整性
    """
    if not ocr_text or not ocr_text.strip():
        return []

    paragraphs = re.split(r'\n{2,}', ocr_text.strip())
    segments = []
    for para in paragraphs:
        para = para.strip()
        if not para or len(para) < 4:
            continue
        # 长段落按句号/换行再拆分
        if len(para) > max_len:
            sentences = re.split(r'[。\n]', para)
            buf = ""
            for s in sentences:
                s = s.strip()
                if not s:
                    continue
                if len(buf) + len(s) > max_len:
                    if buf:
                        segments.append(buf)
                    buf = s
                else:
                    buf = buf + "。" + s if buf else s
            if buf:
                segments.append(buf)
        else:
            segments.append(para)
    return segments


def semantic_match(checkpoint_text: str, ocr_text: str,
                   threshold: float = 0.45) -> Dict:
    """
    对一条检查点与 OCR 文本做语义匹配

    参数:
        checkpoint_text: 具体检查点内容（可能多行）
        ocr_text: 聚合后的 OCR 文本
        threshold: 语义相似度阈值，>=此值判定为匹配

    返回: {
        "matched": bool,
        "score": float,          # 最高相似度得分
        "avg_score": float,      # 各检查条目的平均得分
        "details": [             # 每个检查条目的匹配详情
            {
                "checkpoint_item": str,
                "best_match_text": str,
                "similarity": float,
                "matched": bool
            }
        ]
    }
    """
    if not checkpoint_text or not checkpoint_text.strip():
        return {"matched": False, "score": 0.0, "avg_score": 0.0,
                "details": [], "reason": "检查点为空"}

    if not ocr_text or not ocr_text.strip():
        return {"matched": False, "score": 0.0, "avg_score": 0.0,
                "details": [], "reason": "OCR文本为空"}

    model = get_model()

    # 拆分检查点和 OCR 文本
    checkpoint_items = split_checkpoint_lines(checkpoint_text)
    ocr_segments = split_ocr_into_segments(ocr_text)

    if not ocr_segments:
        return {"matched": False, "score": 0.0, "avg_score": 0.0,
                "details": [], "reason": "OCR文本无有效内容"}

    # 编码
    cp_embeddings = model.encode(checkpoint_items, normalize_embeddings=True)
    ocr_embeddings = model.encode(ocr_segments, normalize_embeddings=True)

    # 计算相似度矩阵: (n_checkpoints, n_segments)
    sim_matrix = np.dot(cp_embeddings, ocr_embeddings.T)

    details = []
    scores = []
    for i, cp_item in enumerate(checkpoint_items):
        best_idx = int(np.argmax(sim_matrix[i]))
        best_score = float(sim_matrix[i][best_idx])
        scores.append(best_score)
        details.append({
            "checkpoint_item": cp_item[:100],
            "best_match_text": ocr_segments[best_idx][:100],
            "similarity": round(best_score, 4),
            "matched": best_score >= threshold
        })

    max_score = max(scores) if scores else 0.0
    avg_score = sum(scores) / len(scores) if scores else 0.0
    # 整体判定：平均分 >= 阈值，或最高分 >= 阈值+0.1
    overall_matched = avg_score >= threshold or max_score >= (threshold + 0.1)

    return {
        "matched": overall_matched,
        "score": round(max_score, 4),
        "avg_score": round(avg_score, 4),
        "details": details
    }


def batch_semantic_match(items: List[Dict], threshold: float = 0.45) -> List[Dict]:
    """
    批量语义匹配
    items: [{"checkpoint": str, "ocr_text": str, "req_id": int}, ...]
    """
    results = []
    for item in items:
        result = semantic_match(
            item.get("checkpoint", ""),
            item.get("ocr_text", ""),
            threshold
        )
        result["req_id"] = item.get("req_id")
        results.append(result)
    return results
