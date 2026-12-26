-- ============================================================
-- Knows M1 对象存储元数据增量脚本（待人工验证，不实际连库）
-- 决策依据：M1 执行计划（默认选项 1A/2A/3A/4A）
-- 内容：
--   PART 1  knows_resume 补列 storage_provider（旧行保持空串=历史本地文件，读路径回落 knows.resume.storePath）
--   PART 2  knows_knowledge 补原文对象元数据列与可选索引 idx_knowledge_source
--   PART 3  执行后验证查询（只读，人工核对）
--   PART 4  回滚说明（删列属不可逆，M1 不提供自动回滚）
-- 前置依赖：已执行 knows_deploy_20260825.sql（knows_resume / knows_knowledge 基础表已存在）
-- 幂等：全部补列/补索引先查 information_schema 判断不存在后再动态执行，重复执行安全；
--       不改历史脚本、不删除旧列、不对旧行做数据回填。
-- 日期：2026-12-26
-- ============================================================


-- ################ PART 1/4 knows_resume 补列 storage_provider（幂等） ################
SET @col_exists := (
    SELECT COUNT(*)
    FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'knows_resume'
      AND COLUMN_NAME = 'storage_provider'
);
SET @ddl := IF(@col_exists = 0,
    'ALTER TABLE knows_resume ADD COLUMN storage_provider varchar(16) NOT NULL DEFAULT '''' COMMENT ''对象存储提供者（local/minio；空=历史本地文件）''',
    'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;


-- ################ PART 2/4 knows_knowledge 补原文对象元数据列与索引（幂等） ################

-- 2.1 source_object_key varchar(255) not null default ''
SET @col_exists := (
    SELECT COUNT(*)
    FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'knows_knowledge'
      AND COLUMN_NAME = 'source_object_key'
);
SET @ddl := IF(@col_exists = 0,
    'ALTER TABLE knows_knowledge ADD COLUMN source_object_key varchar(255) NOT NULL DEFAULT '''' COMMENT ''知识原文对象键''',
    'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 2.2 source_file_name varchar(255) not null default ''
SET @col_exists := (
    SELECT COUNT(*)
    FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'knows_knowledge'
      AND COLUMN_NAME = 'source_file_name'
);
SET @ddl := IF(@col_exists = 0,
    'ALTER TABLE knows_knowledge ADD COLUMN source_file_name varchar(255) NOT NULL DEFAULT '''' COMMENT ''知识原文文件名''',
    'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 2.3 source_file_type varchar(16) not null default ''
SET @col_exists := (
    SELECT COUNT(*)
    FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'knows_knowledge'
      AND COLUMN_NAME = 'source_file_type'
);
SET @ddl := IF(@col_exists = 0,
    'ALTER TABLE knows_knowledge ADD COLUMN source_file_type varchar(16) NOT NULL DEFAULT '''' COMMENT ''知识原文文件类型''',
    'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 2.4 source_file_size bigint not null default 0
SET @col_exists := (
    SELECT COUNT(*)
    FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'knows_knowledge'
      AND COLUMN_NAME = 'source_file_size'
);
SET @ddl := IF(@col_exists = 0,
    'ALTER TABLE knows_knowledge ADD COLUMN source_file_size bigint NOT NULL DEFAULT 0 COMMENT ''知识原文文件大小（字节）''',
    'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 2.5 source_file_hash char(64) not null default ''
SET @col_exists := (
    SELECT COUNT(*)
    FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'knows_knowledge'
      AND COLUMN_NAME = 'source_file_hash'
);
SET @ddl := IF(@col_exists = 0,
    'ALTER TABLE knows_knowledge ADD COLUMN source_file_hash char(64) NOT NULL DEFAULT '''' COMMENT ''知识原文 SHA-256''',
    'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 2.6 source_storage_provider varchar(16) not null default ''
SET @col_exists := (
    SELECT COUNT(*)
    FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'knows_knowledge'
      AND COLUMN_NAME = 'source_storage_provider'
);
SET @ddl := IF(@col_exists = 0,
    'ALTER TABLE knows_knowledge ADD COLUMN source_storage_provider varchar(16) NOT NULL DEFAULT '''' COMMENT ''知识原文存储提供者（local/minio）''',
    'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 2.7 可选索引 idx_knowledge_source(source_object_key)：按原文对象回收时使用
SET @idx_exists := (
    SELECT COUNT(*)
    FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'knows_knowledge'
      AND INDEX_NAME = 'idx_knowledge_source'
);
SET @ddl := IF(@idx_exists = 0,
    'ALTER TABLE knows_knowledge ADD INDEX idx_knowledge_source (source_object_key)',
    'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;


-- ################ PART 3/4 执行后验证查询（只读） ################
-- 1) 确认 knows_resume.storage_provider 列存在（默认空串，旧行无需回填）
--    SHOW COLUMNS FROM knows_resume LIKE 'storage_provider';
--
-- 2) 确认 knows_knowledge 原文元数据列存在
--    SHOW COLUMNS FROM knows_knowledge LIKE 'source_%';
--
-- 3) 确认索引 idx_knowledge_source 存在
--    SHOW INDEX FROM knows_knowledge WHERE Key_name = 'idx_knowledge_source';
--
-- 4) 确认旧行取值保持默认（旧数据不丢、空串表示历史本地文件）
--    SELECT COUNT(*) AS resume_with_provider FROM knows_resume WHERE storage_provider <> '';
--    SELECT COUNT(*) AS knowledge_with_source_object FROM knows_knowledge WHERE source_object_key <> '';


-- ################ PART 4/4 回滚说明（按需人工确认，M1 不自动回滚） ################
-- 警告：删除列属不可逆操作，会永久丢失已保存的对象键与元数据；如确需回滚须先人工确认并完整备份。
-- 如需人工回滚存储（确认无新数据依赖后，经负责人批准再单独执行）：
-- ALTER TABLE knows_knowledge DROP INDEX idx_knowledge_source;
-- ALTER TABLE knows_knowledge DROP COLUMN source_storage_provider;
-- ALTER TABLE knows_knowledge DROP COLUMN source_file_hash;
-- ALTER TABLE knows_knowledge DROP COLUMN source_file_size;
-- ALTER TABLE knows_knowledge DROP COLUMN source_file_type;
-- ALTER TABLE knows_knowledge DROP COLUMN source_file_name;
-- ALTER TABLE knows_knowledge DROP COLUMN source_object_key;
-- ALTER TABLE knows_resume DROP COLUMN storage_provider;
