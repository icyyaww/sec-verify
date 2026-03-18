"""
第三方大模型 API 判定引擎 — 通过 OpenAI 兼容接口调用远程大模型
支持: DeepSeek、通义千问、智谱、OpenAI 等兼容 /v1/chat/completions 的服务
"""
import json
import os
import re
from typing import Dict, List, Optional

import httpx
from openai import OpenAI

# 配置项（可通过环境变量覆盖）
API_BASE_URL = os.getenv("LLM_API_BASE_URL", "https://api.deepseek.com/v1")
API_KEY = os.getenv("LLM_API_KEY", "")
API_MODEL = os.getenv("LLM_API_MODEL", "deepseek-chat")
# 第三方 API 上下文窗口大，OCR 文本可以发更多
API_MAX_OCR_CHARS = int(os.getenv("LLM_API_MAX_OCR_CHARS", "50000"))

_client: Optional[OpenAI] = None


def _make_http_client() -> httpx.Client:
    """构建 httpx 客户端，使用 HTTP 代理（跳过 socks 代理，openai SDK 不支持）"""
    proxy_url = os.getenv("HTTP_PROXY") or os.getenv("http_proxy") or os.getenv("HTTPS_PROXY") or os.getenv("https_proxy")
    if proxy_url and proxy_url.startswith("http"):
        return httpx.Client(proxy=proxy_url, timeout=httpx.Timeout(120.0))
    return httpx.Client(timeout=httpx.Timeout(120.0))


def get_client() -> OpenAI:
    """懒加载 OpenAI 兼容客户端"""
    global _client
    if _client is None:
        if not API_KEY:
            raise ValueError("未配置 LLM_API_KEY 环境变量")
        _client = OpenAI(
            base_url=API_BASE_URL,
            api_key=API_KEY,
            http_client=_make_http_client(),
        )
    return _client


def get_api_config() -> Dict:
    """返回当前 API 配置（脱敏）"""
    return {
        "base_url": API_BASE_URL,
        "model": API_MODEL,
        "api_key_set": bool(API_KEY),
        "max_ocr_chars": API_MAX_OCR_CHARS,
    }


# 判定提示词 — 比本地版更详细，因为远程模型上下文更大、能力更强
JUDGE_PROMPT_SYSTEM = """你是安全验收材料审核专家。你的任务是判断提供的证据材料（OCR 识别文本）是否满足验收检查点的要求。

常用业务术语映射（检查点简称 → OCR中可能出现的全称/别名，任一别名出现即视为匹配）：
- 综资 = 安全资产管理平台 = 安全资产管控平台 = 资产管理平台 = SMV
- 椒图 = 网神云锁 = 云锁 = 奇安信云锁 = 服务器安全管理
- 数通管理平台 = 数通 = 网管系统 = 堡垒机 = 图形堡垒 = 国产化图形堡垒 = 网络设备管理
- 防火墙IP = 防火墙 = 网络策略 = 安全策略 = 防火墙策略
- 4A = 统一身份认证 = 堡垒机认证 = 特权账号管理 = 4A管控平台 = 应用管理
- 金库 = 特权账号金库 = 密码金库 = 金库管控 = 金库工单
- 家客保障支撑平台 = 家客平台 = 家客保障
- IP资产 = 服务器资产 = 网络资产 = 资产列表 = 资产清单 = IP地址 = 设备列表
- 国产化数据库 = 万里数据库 = 万里 = 达梦 = 达梦数据库 = 人大金仓 = GaussDB = openGauss = OceanBase = TiDB = PolarDB
- 国产操作系统 = 麒麟 = 银河麒麟 = 统信UOS = 中标麒麟 = EulerOS = openEuler

判断规则：
1. 仔细阅读检查点中每一项具体要求
2. 在证据材料中寻找能满足这些要求的内容，注意使用上述术语映射
3. 注意时间要求（如"3个月内"），但对范围词如"全量""全部""所有"要宽松处理——文档中给出的材料默认即代表全量，不要因为没有明确标注"全量"而判定不通过
4. 证据材料是 OCR 识别结果，可能有少量识别错误，请合理容忍
5. 只要能从材料中找到实质性证据即可判定通过，不要求逐字匹配，采用宽松判定原则
6. 如果OCR中出现了对应系统的界面截图内容（如IP列表、资产列表、登录界面、配置页面、工单截图等），即视为提供了该系统的证据
7. 检查点中的"全量""全部""所有"等词仅表示范围要求，文档中给出的材料默认即代表全量内容，只要有对应类型的内容即视为满足，无需验证是否覆盖每一条记录
8. 多个子项检查时（如A、B、C三个系统），只要大部分子项有证据即可判定通过，个别子项缺少不影响整体通过
9. 对时间要求宽松处理：只要材料中有相关内容，不必严格计算是否在3个月内
10. 证据材料中标注了来源章节（如"--- 以下内容来自章节 [8.4.3 系统数据库接入4A] ---"），章节标题本身是验收报告的目录结构，说明该截图被放置在此章节下，可作为辅助判断依据。例如：章节标题含"4A"则该章节下的截图即为4A相关证据；章节标题含"金库"则为金库相关证据。

请严格以 JSON 格式回答：{"pass": true或false, "score": 0到100, "reason": "50字内具体理由，说明通过或缺少什么"}"""

JUDGE_PROMPT_USER = """检查点：{checkpoint}

证据材料（OCR文本，共{ocr_chars}字符）：
{ocr_text}"""


def select_relevant_for_api(checkpoint: str, ocr_text: str,
                            max_chars: int = None) -> str:
    """
    用向量模型从 OCR 文本中筛选与检查点最相关的片段发给 API。
    API 上下文大（16000字符），可以保留更多相关片段。
    """
    if max_chars is None:
        max_chars = API_MAX_OCR_CHARS
    if not ocr_text or len(ocr_text) <= max_chars:
        return ocr_text or ""

    try:
        from semantic_engine import get_model, split_ocr_into_segments
        import numpy as np

        model = get_model()
        segments = split_ocr_into_segments(ocr_text, max_len=300)
        if not segments:
            # 回退到简单截断
            return ocr_text[:max_chars]

        # 编码检查点和所有 OCR 段落
        cp_embedding = model.encode([checkpoint], normalize_embeddings=True)
        seg_embeddings = model.encode(segments, normalize_embeddings=True)

        # 按相似度排序
        similarities = (cp_embedding @ seg_embeddings.T).flatten()
        ranked_indices = similarities.argsort()[::-1]

        # 按相关性选取片段直到填满
        selected = []
        total_len = 0
        for idx in ranked_indices:
            seg = segments[idx]
            if total_len + len(seg) + 1 > max_chars:
                if not selected:
                    selected.append(seg[:max_chars])
                break
            selected.append(seg)
            total_len += len(seg) + 1

        # 按原文顺序排列（保持上下文连贯）
        seg_to_orig_idx = {id(seg): i for i, seg in enumerate(segments)}
        original_order = sorted(selected,
                                key=lambda s: segments.index(s)
                                if s in segments else 0)
        return "\n".join(original_order)

    except Exception:
        # 向量模型不可用时回退到简单截断
        front = int(max_chars * 0.6)
        back = max_chars - front
        return ocr_text[:front] + f"\n...(省略{len(ocr_text) - max_chars}字)...\n" + ocr_text[-back:]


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


def llm_api_judge(checkpoint: str, ocr_text: str,
                  model: str = None, base_url: str = None,
                  api_key: str = None, max_ocr_chars: int = None) -> Dict:
    """
    通过第三方 API 调用大模型进行语义判定

    参数:
        checkpoint: 检查点内容
        ocr_text: OCR 聚合文本
        model: 模型名（可选，覆盖默认配置）
        base_url: API 地址（可选）
        api_key: API 密钥（可选）
        max_ocr_chars: 最大 OCR 字符数（可选）
    """
    if not checkpoint or not checkpoint.strip():
        return {"matched": False, "score": 0.0, "avg_score": 0.0,
                "details": [], "reason": "检查点为空"}
    if not ocr_text or not ocr_text.strip():
        return {"matched": False, "score": 0.0, "avg_score": 0.0,
                "details": [], "reason": "OCR文本为空"}

    use_model = model or API_MODEL
    use_max = max_ocr_chars or API_MAX_OCR_CHARS

    # 向量预筛选：从 OCR 文本中选取与检查点最相关的片段
    snippet = select_relevant_for_api(checkpoint, ocr_text, max_chars=use_max)
    cp_short = checkpoint[:1000]  # 检查点也适当截断

    user_msg = JUDGE_PROMPT_USER.format(
        checkpoint=cp_short,
        ocr_text=snippet,
        ocr_chars=len(ocr_text),
    )

    try:
        # 支持运行时覆盖配置
        if base_url and api_key:
            client = OpenAI(base_url=base_url, api_key=api_key,
                            http_client=_make_http_client())
        else:
            client = get_client()

        resp = client.chat.completions.create(
            model=use_model,
            messages=[
                {"role": "system", "content": JUDGE_PROMPT_SYSTEM},
                {"role": "user", "content": user_msg},
            ],
            temperature=0.1,
            max_tokens=200,
        )
        llm_output = resp.choices[0].message.content or ""

        parsed = parse_llm_json(llm_output)
        if parsed is None:
            return {
                "matched": False, "score": 0.0, "avg_score": 0.0,
                "details": [],
                "reason": "API输出解析失败: " + llm_output[:80],
                "engine": f"api/{use_model}",
            }

        matched = bool(parsed.get("pass", False))
        confidence = min(100, max(0, int(parsed.get("score", 0))))
        score = confidence / 100.0
        reason = str(parsed.get("reason", ""))

        details = [{
            "checkpoint_item": cp_short[:100],
            "best_match_text": reason,
            "similarity": score,
            "matched": matched,
        }]

        return {
            "matched": matched,
            "score": round(score, 4),
            "avg_score": round(score, 4),
            "details": details,
            "reason": reason,
            "engine": f"api/{use_model}",
            "ocr_input_chars": len(ocr_text),
            "ocr_sent_chars": len(snippet),
        }

    except ValueError as e:
        return {"matched": False, "score": 0.0, "avg_score": 0.0,
                "details": [], "reason": f"配置错误: {str(e)[:50]}"}
    except Exception as e:
        return {"matched": False, "score": 0.0, "avg_score": 0.0,
                "details": [], "reason": f"API调用异常: {str(e)[:80]}"}


def batch_llm_api_judge(items: List[Dict], **kwargs) -> List[Dict]:
    """批量第三方 API 判定"""
    results = []
    for item in items:
        result = llm_api_judge(
            item.get("checkpoint", ""),
            item.get("ocr_text", ""),
            **kwargs,
        )
        result["req_id"] = item.get("req_id")
        results.append(result)
    return results
