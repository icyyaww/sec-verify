"""
sec-verify OCR + LLM 语义判定服务 — FastAPI + RapidOCR + Ollama/API
端口: 8100

支持两种 LLM 判定引擎：
  - local: Ollama 本地模型（qwen2.5:7b），用向量模型预筛选相关片段
  - api:   第三方大模型 API（OpenAI 兼容格式），支持大上下文窗口
"""
import os
import time
from typing import Dict, List, Optional

from fastapi import FastAPI, File, UploadFile
from fastapi.responses import JSONResponse
from pydantic import BaseModel

from ocr_engine import get_ocr, ocr_image_bytes
from llm_engine import llm_judge, batch_llm_judge
from llm_api_engine import llm_api_judge, batch_llm_api_judge, get_api_config
from rag_engine import build_index, rag_match, clear_index, get_index_info

app = FastAPI(title="sec-verify-ocr", version="4.0.0")

# 默认引擎：local（Ollama 本地），可通过环境变量或请求参数切换
DEFAULT_ENGINE = os.getenv("LLM_ENGINE", "local")  # local | api


@app.on_event("startup")
async def startup():
    """启动时预热 OCR 模型"""
    print("正在预热 RapidOCR 模型...")
    get_ocr()
    print("RapidOCR 模型加载完成")
    print(f"默认 LLM 判定引擎: {DEFAULT_ENGINE}")
    if DEFAULT_ENGINE == "api":
        config = get_api_config()
        print(f"  API 配置: model={config['model']}, key_set={config['api_key_set']}")
    else:
        print("  本地引擎: Ollama qwen2.5:7b（向量预筛选 + LLM 判定）")


@app.get("/health")
async def health():
    engine_info = {"default_engine": DEFAULT_ENGINE}
    if DEFAULT_ENGINE == "api":
        engine_info.update(get_api_config())
    else:
        engine_info["llm"] = "ollama/qwen2.5:7b"
    return {"status": "ok", "engine": "rapidocr", **engine_info}


# ========== 引擎配置端点 ==========

@app.get("/engine/config")
async def engine_config():
    """查看当前引擎配置"""
    return {
        "default_engine": DEFAULT_ENGINE,
        "local": {
            "model": "qwen2.5:7b",
            "max_ocr_chars": 2000,
            "description": "Ollama 本地推理 + 向量预筛选",
        },
        "api": get_api_config(),
    }


# ========== OCR 端点 ==========

@app.post("/ocr/image")
async def ocr_single(file: UploadFile = File(...)):
    """单张图片 OCR 识别"""
    start = time.time()
    content = await file.read()
    result = ocr_image_bytes(content, filename=file.filename or "")
    elapsed = int((time.time() - start) * 1000)
    result["processing_time_ms"] = elapsed
    return result


@app.post("/ocr/batch")
async def ocr_batch(files: List[UploadFile] = File(...)):
    """批量 OCR（最多 10 张）"""
    if len(files) > 10:
        return JSONResponse(status_code=400, content={"error": "最多支持 10 张图片"})

    results = []
    for f in files:
        start = time.time()
        content = await f.read()
        result = ocr_image_bytes(content, filename=f.filename or "")
        elapsed = int((time.time() - start) * 1000)
        result["processing_time_ms"] = elapsed
        result["filename"] = f.filename
        results.append(result)

    return {"results": results}


# ========== LLM 语义判定端点 ==========

class SemanticMatchRequest(BaseModel):
    """单条语义判定请求"""
    checkpoint: str       # 具体检查点内容
    ocr_text: str         # OCR 聚合文本
    threshold: float = 0.45  # 保留兼容
    engine: Optional[str] = None  # 指定引擎: local / api（为空使用默认）


class BatchMatchItem(BaseModel):
    """批量判定中的单个条目"""
    req_id: int
    checkpoint: str
    ocr_text: str


class BatchMatchRequest(BaseModel):
    """批量语义判定请求"""
    items: List[BatchMatchItem]
    threshold: float = 0.45
    engine: Optional[str] = None  # 指定引擎: local / api


def _dispatch_judge(checkpoint: str, ocr_text: str,
                    engine: Optional[str] = None) -> Dict:
    """根据引擎类型分发到对应的判定函数"""
    use_engine = engine or DEFAULT_ENGINE
    if use_engine == "api":
        return llm_api_judge(checkpoint, ocr_text)
    else:
        return llm_judge(checkpoint, ocr_text)


@app.post("/match/semantic")
async def match_semantic(req: SemanticMatchRequest):
    """单条 LLM 语义判定：检查点 vs OCR 文本"""
    start = time.time()
    result = _dispatch_judge(req.checkpoint, req.ocr_text, engine=req.engine)
    elapsed = int((time.time() - start) * 1000)
    result["processing_time_ms"] = elapsed
    return result


@app.post("/match/batch")
async def match_batch(req: BatchMatchRequest):
    """批量 LLM 语义判定"""
    start = time.time()
    use_engine = req.engine or DEFAULT_ENGINE

    if use_engine == "api":
        items = [{"req_id": it.req_id, "checkpoint": it.checkpoint,
                  "ocr_text": it.ocr_text} for it in req.items]
        results = batch_llm_api_judge(items)
    else:
        items = [{"req_id": it.req_id, "checkpoint": it.checkpoint,
                  "ocr_text": it.ocr_text} for it in req.items]
        results = batch_llm_judge(items)

    elapsed = int((time.time() - start) * 1000)
    return {
        "results": results,
        "total": len(results),
        "matched_count": sum(1 for r in results if r["matched"]),
        "processing_time_ms": elapsed,
        "engine": use_engine,
    }


# ========== RAG 全文检索端点 ==========

class RagSegment(BaseModel):
    """OCR 段落（含来源信息）"""
    text: str
    section_number: str = ''
    section_title: str = ''
    file_name: str = ''
    file_id: int = 0


class RagBuildRequest(BaseModel):
    """构建 RAG 索引请求"""
    run_id: int
    segments: List[RagSegment]


class RagMatchRequest(BaseModel):
    """RAG 检索 + 判定请求"""
    run_id: int
    checkpoint: str
    top_k: int = 20
    engine: Optional[str] = None


@app.post("/rag/build")
async def rag_build(req: RagBuildRequest):
    """构建全局 OCR 向量索引（每个 run 独立）"""
    start = time.time()
    segments_data = [s.dict() for s in req.segments]
    result = build_index(req.run_id, segments_data)
    elapsed = int((time.time() - start) * 1000)
    result['build_time_ms'] = elapsed
    return result


@app.post("/rag/match")
async def rag_match_endpoint(req: RagMatchRequest):
    """RAG 跨章节检索 + LLM 存在性判定"""
    start = time.time()
    use_engine = req.engine or DEFAULT_ENGINE
    result = rag_match(req.run_id, req.checkpoint,
                       top_k=req.top_k, engine=use_engine)
    elapsed = int((time.time() - start) * 1000)
    result['processing_time_ms'] = elapsed
    return result


@app.delete("/rag/index/{run_id}")
async def rag_delete_index(run_id: int):
    """清除指定任务的 RAG 索引"""
    clear_index(run_id)
    return {"status": "ok", "run_id": run_id}


@app.get("/rag/index/{run_id}")
async def rag_index_info(run_id: int):
    """查询 RAG 索引信息"""
    return get_index_info(run_id)


if __name__ == "__main__":
    import uvicorn
    uvicorn.run("main:app", host="0.0.0.0", port=8100, reload=True)
