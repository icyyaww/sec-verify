"""
RAG 全文检索引擎 — 构建全局 OCR 向量索引，跨章节检索最相关证据

解决问题：XLSX 需求项章节号与 DOCX 章节号不一一对应时，
         仍能从全局 OCR 文本中找到相关证据。

流程：
  1. build_index(segments): 接收所有 OCR 段落（含来源信息），构建向量索引
  2. retrieve(query, top_k): 用检查点文本检索最相关的 OCR 段落
  3. 将检索到的段落发给 LLM 做存在性判定
"""
import time
from typing import Dict, List, Optional

import numpy as np

from semantic_engine import get_model, split_ocr_into_segments

# 内存中的向量索引，按 runId 隔离
_indexes: Dict[int, dict] = {}


class OcrSegment:
    """OCR 段落（带来源信息）"""
    __slots__ = ['text', 'section_number', 'section_title', 'file_name', 'file_id']

    def __init__(self, text: str, section_number: str = '',
                 section_title: str = '', file_name: str = '', file_id: int = 0):
        self.text = text
        self.section_number = section_number
        self.section_title = section_title
        self.file_name = file_name
        self.file_id = file_id

    def to_dict(self) -> dict:
        return {
            'text': self.text,
            'section_number': self.section_number,
            'section_title': self.section_title,
            'file_name': self.file_name,
            'file_id': self.file_id,
        }


def build_index(run_id: int, segments: List[dict]) -> dict:
    """
    构建全局 OCR 向量索引。

    参数:
        run_id: 任务 ID
        segments: OCR 段落列表，每项包含:
            - text: OCR 文本
            - section_number: 来源章节号
            - section_title: 来源章节标题
            - file_name: 来源文件名
            - file_id: 来源文件 ID

    返回: 索引统计信息
    """
    model = get_model()

    # 将长文本切分为适合编码的段落
    parsed_segments: List[OcrSegment] = []
    for seg_data in segments:
        raw_text = seg_data.get('text', '')
        if not raw_text or not raw_text.strip():
            continue

        # 切分为小段落（每段 ≤300 字符）
        sub_segments = split_ocr_into_segments(raw_text, max_len=300)
        for sub in sub_segments:
            if len(sub.strip()) < 4:
                continue
            parsed_segments.append(OcrSegment(
                text=sub,
                section_number=seg_data.get('section_number', ''),
                section_title=seg_data.get('section_title', ''),
                file_name=seg_data.get('file_name', ''),
                file_id=seg_data.get('file_id', 0),
            ))

    if not parsed_segments:
        _indexes[run_id] = {'segments': [], 'embeddings': None, 'count': 0}
        return {'run_id': run_id, 'segment_count': 0, 'status': 'empty'}

    # 批量编码所有段落
    texts = [s.text for s in parsed_segments]
    embeddings = model.encode(texts, normalize_embeddings=True, batch_size=64)

    _indexes[run_id] = {
        'segments': parsed_segments,
        'embeddings': embeddings,
        'count': len(parsed_segments),
    }

    return {
        'run_id': run_id,
        'segment_count': len(parsed_segments),
        'status': 'ok',
    }


def retrieve(run_id: int, query: str, top_k: int = 20) -> List[dict]:
    """
    从全局索引中检索与查询最相关的 OCR 段落。

    参数:
        run_id: 任务 ID
        query: 检查点文本
        top_k: 返回最相关的段落数

    返回: 相关段落列表（按相似度降序），每项包含 text, similarity, 来源信息
    """
    index = _indexes.get(run_id)
    if not index or index['count'] == 0:
        return []

    model = get_model()
    query_emb = model.encode([query], normalize_embeddings=True)

    # 计算余弦相似度
    similarities = (query_emb @ index['embeddings'].T).flatten()

    # 取 Top-K
    k = min(top_k, len(similarities))
    top_indices = similarities.argsort()[::-1][:k]

    results = []
    for idx in top_indices:
        seg = index['segments'][idx]
        sim = float(similarities[idx])
        if sim < 0.1:  # 过滤掉完全不相关的
            continue
        result = seg.to_dict()
        result['similarity'] = round(sim, 4)
        results.append(result)

    return results


def rag_match(run_id: int, checkpoint: str, top_k: int = 20,
              engine: str = 'api') -> Dict:
    """
    RAG 全文检索 + LLM 存在性判定。

    流程：
      1. 将检查点拆分为子项，每个子项独立检索 Top-K
      2. 合并去重所有检索结果
      3. 将合并后的段落发给 LLM 做整体判定

    返回: 与 /match/semantic 兼容的结果格式
    """
    if not checkpoint or not checkpoint.strip():
        return {"matched": False, "score": 0.0, "avg_score": 0.0,
                "details": [], "reason": "检查点为空"}

    # 1. 拆分检查点为子项，每个子项独立检索
    from semantic_engine import split_checkpoint_lines
    sub_items = split_checkpoint_lines(checkpoint)

    # 用每个子项 + 整体检查点分别检索，合并去重
    seen_texts = set()
    retrieved = []
    per_item_k = max(10, top_k // len(sub_items)) if sub_items else top_k

    for item in sub_items:
        results = retrieve(run_id, item, top_k=per_item_k)
        for r in results:
            txt = r['text']
            if txt not in seen_texts:
                seen_texts.add(txt)
                retrieved.append(r)

    # 再用整体检查点检索一次补充
    full_results = retrieve(run_id, checkpoint, top_k=top_k)
    for r in full_results:
        txt = r['text']
        if txt not in seen_texts:
            seen_texts.add(txt)
            retrieved.append(r)

    # 1.5 关键词/别名补充检索（在截断之前执行，确保别名命中的段落不被丢弃）
    # 别名命中的段落给高优先级（0.85），保证进入最终证据
    keyword_hits = []  # 单独收集，确保不被截断
    index = _indexes.get(run_id)
    if index and index['count'] > 0:
        import re
        # 提取检查点中的关键名词（2字以上的中文词、英文词）
        keywords = set(re.findall(r'[\u4e00-\u9fff]{2,6}', checkpoint))
        # 术语映射：检查点简称 → OCR 中可能出现的全称/别名
        _alias_map = {
            '国产化数据库': ['万里', '达梦', '人大金仓', 'GaussDB', 'openGauss', 'OceanBase'],
            '国产操作系统': ['麒麟', '银河麒麟', '统信UOS', 'EulerOS', 'openEuler', 'Anolis'],
            '综资': ['安全资产管理', '安全资产管控', '资产管理平台', 'SMV'],
            '椒图': ['网神云锁', '云锁', '奇安信云锁', '服务器安全管理'],
            '数通': ['堡垒机', '图形堡垒', '国产化图形堡垒', '网络设备管理', '数通管理'],
            '防火墙': ['防火墙策略', '网络策略', '安全策略', 'firewall'],
            '金库': ['特权账号金库', '金库工单', '密码金库', '金库管控'],
            '4A': ['统一身份认证', '堡垒机认证', '4A管控', '应用管理',
                    '系统资源', '应用系统', '故障工单', '批量登录',
                    '资源标签', '从帐号', '访问方式', '资源名称',
                    '数据库一体机', '数据库资源'],
            '操作系统': ['os-release', 'uname', 'Anolis', 'openEuler', 'BigCloud'],
        }
        # 展开别名
        expanded_kw = set()
        alias_kw = set()  # 来自别名映射的关键词（高优先级）
        for kw in keywords:
            expanded_kw.add(kw)
            for term, aliases in _alias_map.items():
                if term in kw or kw in term:
                    alias_kw.update(aliases)
                    expanded_kw.update(aliases)
        # 也检查检查点中直接出现的术语键
        for term, aliases in _alias_map.items():
            if term in checkpoint:
                alias_kw.update(aliases)
                expanded_kw.update(aliases)

        # 在索引段落中搜索关键词
        for seg in index['segments']:
            if seg.text in seen_texts:
                continue
            text_lower = seg.text.lower()
            hit_alias = False
            hit_kw = False
            for kw in alias_kw:
                if kw.lower() in text_lower:
                    hit_alias = True
                    break
            if not hit_alias:
                for kw in expanded_kw:
                    if kw.lower() in text_lower:
                        hit_kw = True
                        break
            if hit_alias or hit_kw:
                result = seg.to_dict()
                # 别名命中给高分（0.85），普通关键词给中等分（0.5）
                result['similarity'] = 0.85 if hit_alias else 0.5
                result['_keyword_hit'] = True  # 标记为关键词命中
                if hit_alias:
                    keyword_hits.append(result)  # 别名命中单独收集，保证不被截断
                else:
                    retrieved.append(result)
                seen_texts.add(seg.text)

    # 按相似度降序排列，截取 top_k * 2（多子项需要更多上下文）
    retrieved.sort(key=lambda x: x.get('similarity', 0), reverse=True)
    max_segments = top_k * 2
    retrieved = retrieved[:max_segments]

    # 将别名命中的段落强制插入到最终结果前部（不受截断影响）
    if keyword_hits:
        # 去重：如果 retrieved 里已经有同样的文本就跳过
        existing_texts = {r['text'] for r in retrieved}
        unique_hits = [h for h in keyword_hits if h['text'] not in existing_texts]
        # 别名命中段落放在前面，确保 LLM 优先看到
        retrieved = unique_hits + retrieved

    if not retrieved:
        return {"matched": False, "score": 0.0, "avg_score": 0.0,
                "details": [], "reason": "无OCR索引或索引为空"}

    # 2. 拼接检索到的段落作为证据（注入章节标题，帮助 LLM 理解上下文）
    evidence_parts = []
    sources = []
    seen_section_headers = set()  # 避免重复插入同一章节标题
    for r in retrieved:
        src = r.get('section_number', '')
        src_title = r.get('section_title', '')
        # 章节感知注入：首次出现某章节的段落时，插入章节标题作为上下文
        if src and src not in seen_section_headers:
            seen_section_headers.add(src)
            if src_title:
                evidence_parts.append(f"--- 以下内容来自章节 [{src} {src_title}] ---")
            else:
                evidence_parts.append(f"--- 以下内容来自章节 [{src}] ---")
        if src:
            src_label = f"[{src}]"
        else:
            src_label = ""
        evidence_parts.append(f"{src_label} {r['text']}")
        if src and src not in [s['section_number'] for s in sources]:
            sources.append({
                'section_number': r.get('section_number', ''),
                'section_title': r.get('section_title', ''),
                'file_name': r.get('file_name', ''),
                'file_id': r.get('file_id', 0),
                'similarity': r.get('similarity', 0),
            })

    evidence_text = "\n".join(evidence_parts)

    # 3. 调用 LLM 判定
    if engine == 'api':
        from llm_api_engine import llm_api_judge
        result = llm_api_judge(checkpoint, evidence_text)
    else:
        from llm_engine import llm_judge
        result = llm_judge(checkpoint, evidence_text)

    # 4. 补充来源信息
    result['sources'] = sources[:5]  # 最多返回 5 个来源章节
    result['retrieved_count'] = len(retrieved)
    result['top_similarity'] = retrieved[0]['similarity'] if retrieved else 0.0

    return result


def clear_index(run_id: int):
    """清除指定任务的索引"""
    _indexes.pop(run_id, None)


def get_index_info(run_id: int) -> dict:
    """获取索引信息"""
    index = _indexes.get(run_id)
    if not index:
        return {'run_id': run_id, 'exists': False}
    return {
        'run_id': run_id,
        'exists': True,
        'segment_count': index['count'],
    }
