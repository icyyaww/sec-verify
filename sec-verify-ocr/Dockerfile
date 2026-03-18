FROM paddlepaddle/paddle:2.6.1

RUN pip install paddleocr fastapi uvicorn python-multipart Pillow && \
    apt-get update && apt-get install -y libreoffice-core && \
    apt-get clean && rm -rf /var/lib/apt/lists/*

COPY . /app
WORKDIR /app
EXPOSE 8100

CMD ["uvicorn", "main:app", "--host", "0.0.0.0", "--port", "8100"]
