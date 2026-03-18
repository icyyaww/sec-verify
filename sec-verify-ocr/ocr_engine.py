"""
OCR 引擎封装（RapidOCR + ONNX Runtime）：支持图片 OCR 和 EMF 转 PNG
使用 PaddleOCR 模型，ONNX Runtime 推理，无需 PaddlePaddle
"""
import io
import subprocess
import tempfile
from pathlib import Path
from typing import Dict, Optional

from PIL import Image

_ocr_instance = None


def get_ocr():
    """懒加载 RapidOCR 实例"""
    global _ocr_instance
    if _ocr_instance is None:
        from rapidocr_onnxruntime import RapidOCR
        _ocr_instance = RapidOCR()
    return _ocr_instance


def convert_emf_to_png(emf_bytes: bytes) -> Optional[bytes]:
    """使用 soffice headless 将 EMF/WMF 转为 PNG"""
    with tempfile.TemporaryDirectory() as tmpdir:
        emf_path = Path(tmpdir) / "input.emf"
        emf_path.write_bytes(emf_bytes)
        # 使用独立用户目录避免与其他 LO 进程冲突
        user_dir = Path(tmpdir) / "user"
        user_dir.mkdir()
        try:
            subprocess.run(
                [
                    "soffice",
                    f"-env:UserInstallation=file://{user_dir}",
                    "--headless", "--convert-to", "png",
                    "--outdir", tmpdir,
                    str(emf_path),
                ],
                capture_output=True, timeout=60,
            )
            png_path = Path(tmpdir) / "input.png"
            if png_path.exists():
                return png_path.read_bytes()
        except (subprocess.TimeoutExpired, FileNotFoundError) as e:
            print(f"EMF转PNG失败: {e}")
    return None


def ocr_image_bytes(image_bytes: bytes, filename: str = "") -> Dict:
    """
    对图片字节执行 OCR 识别
    返回: { "text": str, "confidence": float, "boxes": [...], "status": "done"|"failed"|"skipped" }
    """
    ext = Path(filename).suffix.lower() if filename else ""

    # EMF/WMF 必须先用 LibreOffice 转 PNG（Pillow 无法正确加载像素数据）
    if ext in (".emf", ".wmf"):
        png_bytes = convert_emf_to_png(image_bytes)
        if png_bytes is None:
            return {"text": "", "confidence": 0.0, "boxes": [], "status": "skipped",
                    "skip_reason": f"EMF/WMF转PNG失败"}
        image_bytes = png_bytes

    # 用 Pillow 打开图片
    try:
        img = Image.open(io.BytesIO(image_bytes))
        if img.mode != "RGB":
            img = img.convert("RGB")
    except Exception:
        return {"text": "", "confidence": 0.0, "boxes": [], "status": "skipped",
                "skip_reason": f"非有效图片格式: {ext}"}

    try:
        ocr = get_ocr()
        # RapidOCR 支持直接传入 PIL Image 或 numpy array
        result, elapse = ocr(img)

        lines = []
        total_conf = 0.0
        count = 0
        boxes = []

        if result:
            for item in result:
                bbox = item[0]      # [[x1,y1],[x2,y2],[x3,y3],[x4,y4]]
                text = item[1]      # 识别文本
                conf = item[2]      # 置信度
                lines.append(text)
                total_conf += conf
                count += 1
                boxes.append({
                    "box": [[float(p[0]), float(p[1])] for p in bbox],
                    "text": text,
                    "confidence": round(float(conf), 4)
                })

        full_text = "\n".join(lines)
        avg_conf = round(total_conf / count, 4) if count > 0 else 0.0

        return {
            "text": full_text,
            "confidence": avg_conf,
            "boxes": boxes,
            "status": "done"
        }
    except Exception as e:
        return {"text": "", "confidence": 0.0, "boxes": [], "status": "failed",
                "skip_reason": str(e)}
