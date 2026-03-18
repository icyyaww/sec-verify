-- sec-verify 数据库建表脚本
-- PostgreSQL 16+
-- 创建日期: 2026-03-10

-- 核验任务主表
CREATE TABLE IF NOT EXISTS verification_run (
    id BIGSERIAL PRIMARY KEY,
    name VARCHAR(200) NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'uploading',
    docx_original_name VARCHAR(500),
    docx_stored_path VARCHAR(1000),
    docx_file_size BIGINT,
    xlsx_original_name VARCHAR(500),
    xlsx_stored_path VARCHAR(1000),
    xlsx_file_size BIGINT,
    total_evidence_files INT DEFAULT 0,
    total_requirements INT DEFAULT 0,
    pass_count INT DEFAULT 0,
    fail_count INT DEFAULT 0,
    pass_rate DECIMAL(5,2),
    report_path VARCHAR(1000),
    started_at TIMESTAMP,
    completed_at TIMESTAMP,
    created_at TIMESTAMP NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMP NOT NULL DEFAULT NOW()
);

-- 章节表
CREATE TABLE IF NOT EXISTS chapter_section (
    id BIGSERIAL PRIMARY KEY,
    run_id BIGINT NOT NULL REFERENCES verification_run(id) ON DELETE CASCADE,
    section_number VARCHAR(50) NOT NULL,
    section_title VARCHAR(500),
    evidence_count INT DEFAULT 0,
    sort_order INT DEFAULT 0,
    created_at TIMESTAMP NOT NULL DEFAULT NOW()
);
CREATE INDEX idx_chapter_section_run ON chapter_section(run_id);

-- 证据文件表
CREATE TABLE IF NOT EXISTS evidence_file (
    id BIGSERIAL PRIMARY KEY,
    run_id BIGINT NOT NULL REFERENCES verification_run(id) ON DELETE CASCADE,
    section_id BIGINT REFERENCES chapter_section(id) ON DELETE SET NULL,
    seq INT DEFAULT 0,
    file_type VARCHAR(20) NOT NULL,
    source_method VARCHAR(50),
    original_rid VARCHAR(100),
    original_target VARCHAR(500),
    stored_path VARCHAR(1000) NOT NULL,
    file_name VARCHAR(500) NOT NULL,
    file_extension VARCHAR(20),
    file_size BIGINT DEFAULT 0,
    contains_rar BOOLEAN DEFAULT FALSE,
    extract_status VARCHAR(20) DEFAULT 'ok',
    extract_note TEXT,
    created_at TIMESTAMP NOT NULL DEFAULT NOW()
);
CREATE INDEX idx_evidence_file_run ON evidence_file(run_id);
CREATE INDEX idx_evidence_file_section ON evidence_file(section_id);

-- OCR 识别结果表
CREATE TABLE IF NOT EXISTS ocr_result (
    id BIGSERIAL PRIMARY KEY,
    evidence_file_id BIGINT NOT NULL REFERENCES evidence_file(id) ON DELETE CASCADE,
    run_id BIGINT NOT NULL REFERENCES verification_run(id) ON DELETE CASCADE,
    ocr_text TEXT,
    confidence DECIMAL(5,2),
    ocr_engine VARCHAR(50) DEFAULT 'paddleocr',
    processing_time_ms BIGINT,
    status VARCHAR(20) NOT NULL DEFAULT 'pending',
    skip_reason VARCHAR(200),
    detail_json JSONB,
    created_at TIMESTAMP NOT NULL DEFAULT NOW()
);
CREATE INDEX idx_ocr_result_file ON ocr_result(evidence_file_id);
CREATE INDEX idx_ocr_result_run ON ocr_result(run_id);

-- 需求清单表
CREATE TABLE IF NOT EXISTS requirement_item (
    id BIGSERIAL PRIMARY KEY,
    run_id BIGINT NOT NULL REFERENCES verification_run(id) ON DELETE CASCADE,
    req_code VARCHAR(50) NOT NULL,
    req_name VARCHAR(500),
    category VARCHAR(200),
    keywords TEXT,
    regex_pattern VARCHAR(500),
    timeliness_days INT,
    sort_order INT DEFAULT 0,
    created_at TIMESTAMP NOT NULL DEFAULT NOW()
);
CREATE INDEX idx_requirement_item_run ON requirement_item(run_id);

-- 匹配判定结果表
CREATE TABLE IF NOT EXISTS match_result (
    id BIGSERIAL PRIMARY KEY,
    run_id BIGINT NOT NULL REFERENCES verification_run(id) ON DELETE CASCADE,
    requirement_id BIGINT NOT NULL REFERENCES requirement_item(id) ON DELETE CASCADE,
    keyword_hit BOOLEAN DEFAULT FALSE,
    regex_hit BOOLEAN DEFAULT FALSE,
    timeliness_hit BOOLEAN DEFAULT FALSE,
    verdict VARCHAR(10) NOT NULL DEFAULT 'FAIL',
    miss_reason TEXT,
    matched_evidence_count INT DEFAULT 0,
    created_at TIMESTAMP NOT NULL DEFAULT NOW()
);
CREATE INDEX idx_match_result_run ON match_result(run_id);

-- 证据链表
CREATE TABLE IF NOT EXISTS evidence_chain (
    id BIGSERIAL PRIMARY KEY,
    match_result_id BIGINT NOT NULL REFERENCES match_result(id) ON DELETE CASCADE,
    evidence_file_id BIGINT REFERENCES evidence_file(id) ON DELETE SET NULL,
    ocr_result_id BIGINT REFERENCES ocr_result(id) ON DELETE SET NULL,
    hit_type VARCHAR(30) NOT NULL,
    hit_detail TEXT,
    confidence DECIMAL(5,2),
    created_at TIMESTAMP NOT NULL DEFAULT NOW()
);
CREATE INDEX idx_evidence_chain_match ON evidence_chain(match_result_id);

-- 提取日志表
CREATE TABLE IF NOT EXISTS extraction_log (
    id BIGSERIAL PRIMARY KEY,
    run_id BIGINT NOT NULL REFERENCES verification_run(id) ON DELETE CASCADE,
    level VARCHAR(10) NOT NULL DEFAULT 'INFO',
    message TEXT NOT NULL,
    stage VARCHAR(20),
    created_at TIMESTAMP NOT NULL DEFAULT NOW()
);
CREATE INDEX idx_extraction_log_run ON extraction_log(run_id);
CREATE INDEX idx_extraction_log_created ON extraction_log(run_id, created_at);
