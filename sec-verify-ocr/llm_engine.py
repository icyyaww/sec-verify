"""
LLM 语义判定引擎 — 用 Ollama 本地大模型做业务语义分析
模型: qwen2.5:7b (本地 CPU 推理，prompt 精简以加速)

改进: 用向量模型预筛选最相关的 OCR 片段发给 LLM，而不是简单截断头尾
"""
import json
import re
from typing import Dict, List, Optional

import requests

OLLAMA_URL = "http://localhost:11434/api/generate"
MODEL_NAME = "qwen2.5:7b"
# 本地模型上下文有限，但通过智能检索可以提高有效信息密度
LOCAL_MAX_OCR_CHARS = 2000

# 精简 prompt，减少 token 数以加速推理
JUDGE_PROMPT = """判断验收检查点是否在证据材料中得到满足。
术语映射：综资=安全资产管理平台/SMV,椒图=网神云锁,数通管理平台=堡垒机/网管系统/国产化图形堡垒,防火墙IP=防火墙/网络策略,4A=统一身份认证/应用管理,金库=特权账号金库/金库工单,家客保障支撑平台=家客平台,国产化数据库=万里/达梦/人大金仓/GaussDB/OceanBase,国产操作系统=麒麟/银河麒麟/统信UOS/EulerOS
重要规则：1)"全量""全部""所有"等词仅表示范围,文档给出的材料默认即为全量;2)多个子项大部分有证据即通过;3)时间要求宽松处理,有内容即可;4)宽松判定,找到实质性证据即通过。

检查点：{checkpoint}

证据材料（OCR文本）：{ocr_text_snippet}

用JSON回答：{{"pass":true或false,"score":0到100,"reason":"20字内理由"}}"""


def select_relevant_segments(checkpoint: str, ocr_text: str,
                             max_chars: int = LOCAL_MAX_OCR_CHARS) -> str:
    """
    用向量模型从 OCR 文本中筛选与检查点最相关的片段，
    替代简单的头尾截断，确保关键信息不被丢弃。
    """
    if not ocr_text or len(ocr_text) <= max_chars:
        return ocr_text or ""

    try:
        from semantic_engine import get_model, split_ocr_into_segments
        import numpy as np

        model = get_model()
        # 将 OCR 文本按段落切分
        segments = split_ocr_into_segments(ocr_text, max_len=300)
        if not segments:
            return ocr_text[:max_chars]

        # 编码检查点和所有 OCR 段落
        cp_embedding = model.encode([checkpoint], normalize_embeddings=True)
        seg_embeddings = model.encode(segments, normalize_embeddings=True)

        # 计算相似度并排序
        similarities = (cp_embedding @ seg_embeddings.T).flatten()
        ranked_indices = similarities.argsort()[::-1]  # 从高到低

        # 按相关性选取片段，直到填满 max_chars
        selected = []
        total_len = 0
        for idx in ranked_indices:
            seg = segments[idx]
            if total_len + len(seg) + 1 > max_chars:
                if not selected:
                    # 至少保留一个片段（截断）
                    selected.append(seg[:max_chars])
                break
            selected.append(seg)
            total_len += len(seg) + 1

        # 按原文顺序排列（保持上下文连贯）
        original_order = sorted(
            [(segments.index(s), s) for s in selected],
            key=lambda x: x[0]
        )
        return "\n".join(s for _, s in original_order)

    except Exception:
        # 向量模型不可用时，回退到改进的截断策略（前 60% + 后 40%）
        front = int(max_chars * 0.6)
        back = max_chars - front
        return ocr_text[:front] + "\n...(省略)...\n" + ocr_text[-back:]


def parse_llm_json(text: str) -> Optional[Dict]:
    """从 LLM 输出中提取 JSON"""
    text = text.strip()
    try:
        return json.loads(text)
    except json.JSONDecodeError:
        pass
    for pat in [r'```json\s*(.*?)\s*```', r'```\s*(.*?)\s*```',
                r'\{[^{}]*"pass"[^{}]*\}', r'\{[^{}]*"score"[^{}]*\}']:
        m = re.search(pat, text, re.DOTALL)
        if m:
            try:
                candidate = m.group(1) if '```' in pat else m.group(0)
                return json.loads(candidate)
            except json.JSONDecodeError:
                continue
    if "true" in text.lower():
        return {"pass": True, "score": 70, "reason": "LLM判定通过"}
    elif "false" in text.lower():
        return {"pass": False, "score": 30, "reason": "LLM判定不通过"}
    return None


def llm_judge(checkpoint: str, ocr_text: str,
              model: str = MODEL_NAME,
              ollama_url: str = OLLAMA_URL) -> Dict:
    """
    用本地 LLM 对一条检查点做语义判定。
    先用向量模型筛选最相关的 OCR 片段，再发给 LLM 判定。
    """
    if not checkpoint or not checkpoint.strip():
        return {"matched": False, "score": 0.0, "avg_score": 0.0,
                "details": [], "reason": "检查点为空"}
    if not ocr_text or not ocr_text.strip():
        return {"matched": False, "score": 0.0, "avg_score": 0.0,
                "details": [], "reason": "OCR文本为空"}

    # 智能筛选最相关的 OCR 片段（替代简单头尾截断）
    snippet = select_relevant_segments(checkpoint, ocr_text,
                                       max_chars=LOCAL_MAX_OCR_CHARS)
    cp_short = checkpoint[:300]

    prompt = JUDGE_PROMPT.format(
        checkpoint=cp_short,
        ocr_text_snippet=snippet
    )

    try:
        resp = requests.post(ollama_url, json={
            "model": model,
            "prompt": prompt,
            "stream": False,
            "options": {
                "temperature": 0.1,
                "num_predict": 100,
            }
        }, timeout=180)
        resp.raise_for_status()
        result = resp.json()
        llm_output = result.get("response", "")

        parsed = parse_llm_json(llm_output)
        if parsed is None:
            return {
                "matched": False, "score": 0.0, "avg_score": 0.0,
                "details": [],
                "reason": "LLM输出解析失败: " + llm_output[:80],
                "engine": f"local/{model}",
            }

        matched = bool(parsed.get("pass", False))
        confidence = min(100, max(0, int(parsed.get("score", 0))))
        score = confidence / 100.0
        reason = str(parsed.get("reason", ""))

        details = [{
            "checkpoint_item": cp_short[:100],
            "best_match_text": reason,
            "similarity": score,
            "matched": matched
        }]

        return {
            "matched": matched,
            "score": round(score, 4),
            "avg_score": round(score, 4),
            "details": details,
            "reason": reason,
            "engine": f"local/{model}",
            "ocr_input_chars": len(ocr_text),
            "ocr_sent_chars": len(snippet),
        }

    except requests.exceptions.ConnectionError:
        return {"matched": False, "score": 0.0, "avg_score": 0.0,
                "details": [], "reason": "Ollama服务未启动"}
    except requests.exceptions.Timeout:
        return {"matched": False, "score": 0.0, "avg_score": 0.0,
                "details": [], "reason": "LLM推理超时(180s)"}
    except Exception as e:
        return {"matched": False, "score": 0.0, "avg_score": 0.0,
                "details": [], "reason": f"LLM异常: {str(e)[:50]}"}


def batch_llm_judge(items: List[Dict],
                    model: str = MODEL_NAME,
                    ollama_url: str = OLLAMA_URL) -> List[Dict]:
    """批量 LLM 判定"""
    results = []
    for item in items:
        result = llm_judge(
            item.get("checkpoint", ""),
            item.get("ocr_text", ""),
            model=model, ollama_url=ollama_url
        )
        result["req_id"] = item.get("req_id")
        results.append(result)
    return results
