"""
sec-verify OCR 服务（精简版，无 PaddleOCR 依赖）
用于在 PaddleOCR 安装完成前提供 API 兼容层
"""
import time
from fastapi import FastAPI, File, UploadFile
from fastapi.responses import JSONResponse
from typing import List

app = FastAPI(title="sec-verify-ocr (lite)", version="1.0.0")


@app.get("/health")
async def health():
    return {"status": "ok", "engine": "lite-stub", "note": "PaddleOCR 未安装，返回占位结果"}


@app.post("/ocr/image")
async def ocr_single(file: UploadFile = File(...)):
    """单张图片 OCR（占位实现）"""
    start = time.time()
    content = await file.read()
    elapsed = int((time.time() - start) * 1000)
    return {
        "text": f"[OCR占位] 文件: {file.filename}, 大小: {len(content)} bytes",
        "confidence": 0.0,
        "boxes": [],
        "status": "done",
        "processing_time_ms": elapsed,
        "note": "PaddleOCR 未就绪，返回占位结果"
    }


@app.post("/ocr/batch")
async def ocr_batch(files: List[UploadFile] = File(...)):
    """批量 OCR（占位实现）"""
    if len(files) > 10:
        return JSONResponse(status_code=400, content={"error": "最多支持 10 张图片"})
    results = []
    for f in files:
        content = await f.read()
        results.append({
            "text": f"[OCR占位] {f.filename}",
            "confidence": 0.0,
            "boxes": [],
            "status": "done",
            "processing_time_ms": 1,
            "filename": f.filename
        })
    return {"results": results}


if __name__ == "__main__":
    import uvicorn
    uvicorn.run("main_lite:app", host="0.0.0.0", port=8100, reload=False)
