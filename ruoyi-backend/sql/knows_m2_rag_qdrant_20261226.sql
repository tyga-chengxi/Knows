-- ============================================================
-- Knows M2 Qdrant 异步 RAG 引擎与离线评测门禁增量脚本（待人工验证，不实际连库）
-- 决策依据：M2 执行计划（默认选项 M2-D1A/D3A）
-- 内容：
--   PART 1  新建 knows_knowledge_document / knows_knowledge_chunk（含 ngram FULLTEXT）/ knows_rag_collection_state
--   PART 2  knows_rag_eval_case 与 knows_rag_eval_report 补列（支持越权/无答案/闲聊用例与 Recall@5/10、nDCG@10、泄漏率）
--   PART 3  新增越权/无答案/闲聊评测样本（按 query_text 幂等守卫）与 knows:rag:reconcile 权限点（仅 role 1/3）
--   PART 4  存量 knows_knowledge 幂等映射入 document/chunk（status=PENDING，供管理端异步触发 RAG_REINDEX）
--   PART 5  执行后验证查询（只读）与注释态回滚说明
-- 前置依赖：已执行 knows_deploy_20260825.sql、knows_agent_upgrade_20260914.sql、knows_m1_object_storage_20261226.sql
-- 幂等：建表 if not exists；补列判 information_schema；菜单/种子按业务键守卫；存量映射按 legacy_knowledge_id 幂等。
-- 日期：2026-12-26
-- ============================================================

SET NAMES utf8mb4;


-- ################ PART 1/5 RAG 文档 / 切片 / 集合版本三表（幂等） ################

create table if not exists knows_knowledge_document (
    doc_id bigint not null auto_increment comment '文档ID',
    owner_id bigint not null comment '归属用户ID',
    title varchar(255) not null comment '文档标题',
    tags varchar(500) default '' comment '逗号分隔标签（受标签位掩码管控）',
    source varchar(255) default '' comment '来源说明',
    is_public char(1) not null default '0' comment '是否公开（0私有 1公开）',
    career_id bigint default null comment '关联职业ID（NULL=通用）',
    source_bucket varchar(64) not null default 'knows-knowledge-src' comment '对象存储桶',
    source_object_key varchar(255) not null default '' comment '原文对象键',
    source_storage_provider varchar(16) not null default '' comment '对象存储提供者（local/minio）',
    source_file_name varchar(255) not null default '' comment '原文件名',
    source_file_type varchar(16) not null default '' comment '文件类型（pdf/docx/txt/md）',
    source_file_size bigint not null default 0 comment '文件大小（字节）',
    source_file_hash char(64) not null default '' comment '文件SHA-256',
    status varchar(16) not null default 'UPLOADED' comment 'UPLOADED/PROCESSING/READY/FAILED/DELETED',
    version int not null default 1 comment '文档版本号',
    chunk_count int not null default 0 comment '当前READY切片数',
    embedding_model varchar(64) default '' comment '向量化模型',
    embedding_version varchar(32) default '' comment '向量版本',
    error_code varchar(64) default null comment '入库失败错误码',
    error_msg varchar(500) default null comment '入库失败原因',
    del_flag char(1) not null default '0' comment '删除标志（0存在 2删除）',
    create_by varchar(64) default '' comment '创建者',
    create_time datetime default current_timestamp comment '创建时间',
    update_by varchar(64) default '' comment '更新者',
    update_time datetime default current_timestamp on update current_timestamp comment '更新时间',
    remark varchar(500) default null comment '备注',
    primary key (doc_id),
    key idx_kdoc_owner_status (owner_id, status),
    key idx_kdoc_public_career (is_public, career_id, status),
    key idx_kdoc_source_key (source_object_key)
) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_general_ci comment='Knows RAG 知识文档主表';

create table if not exists knows_knowledge_chunk (
    chunk_id bigint not null auto_increment comment '切片ID（与Qdrant point_id一致）',
    doc_id bigint not null comment '所属文档ID',
    legacy_knowledge_id bigint default null comment '兼容旧 knows_knowledge.knowledge_id（可空唯一）',
    chunk_index int not null default 0 comment '文档内切片序号（从0开始）',
    title varchar(255) not null default '' comment '切片标题',
    content mediumtext not null comment '切片完整正文（不截断200字）',
    char_count int not null default 0 comment '字符数',
    token_count int not null default 0 comment '估算Token数',
    content_hash char(64) not null default '' comment '正文SHA-256',
    status varchar(16) not null default 'PENDING' comment 'PENDING/EMBEDDED/READY/FAILED/DELETED',
    embedding_model varchar(64) default '' comment '向量模型',
    embedding_version varchar(32) default '' comment '向量版本',
    qdrant_collection varchar(64) default '' comment '所在Qdrant集合名',
    del_flag char(1) not null default '0' comment '删除标志（0存在 2删除）',
    create_by varchar(64) default '' comment '创建者',
    create_time datetime default current_timestamp comment '创建时间',
    update_by varchar(64) default '' comment '更新者',
    update_time datetime default current_timestamp on update current_timestamp comment '更新时间',
    remark varchar(500) default null comment '备注',
    primary key (chunk_id),
    unique key uk_kchunk_legacy (legacy_knowledge_id),
    key idx_kchunk_doc_status (doc_id, status),
    key idx_kchunk_status_coll (status, qdrant_collection),
    fulltext key ft_chunk_content (title, content) with parser ngram
) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_general_ci comment='Knows RAG 知识切片表（含 ngram 全文索引）';

create table if not exists knows_rag_collection_state (
    collection_name varchar(64) not null comment 'Qdrant 物理集合名（如 knows_chunks_v1）',
    alias_name varchar(64) not null default 'knows_chunks_active' comment 'Qdrant 激活别名',
    embedding_model varchar(64) not null default 'text-embedding-v3' comment '向量模型',
    vector_dim int not null default 1024 comment '向量维度',
    distance_metric varchar(16) not null default 'Cosine' comment '距离度量',
    is_active tinyint(1) not null default 0 comment '是否当前激活集合（0否 1是）',
    point_count bigint not null default 0 comment '最近对账点数',
    switched_at datetime(3) default null comment '最近切流时间',
    create_time datetime default current_timestamp comment '创建时间',
    update_time datetime default current_timestamp on update current_timestamp comment '更新时间',
    primary key (collection_name),
    key idx_rag_coll_active (alias_name, is_active)
) engine=InnoDB default charset=utf8mb4 collate=utf8mb4_general_ci comment='Knows Qdrant 集合版本与切流状态表';

insert ignore into knows_rag_collection_state
    (collection_name, alias_name, embedding_model, vector_dim, distance_metric, is_active, point_count)
values
    ('knows_chunks_v1', 'knows_chunks_active', 'text-embedding-v3', 1024, 'Cosine', 1, 0);


-- ################ PART 2/5 评测用例与报表扩展列（幂等） ################

-- 2.1 knows_rag_eval_case 补列
SET @col_exists := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'knows_rag_eval_case' AND COLUMN_NAME = 'case_type');
SET @ddl := IF(@col_exists = 0, 'ALTER TABLE knows_rag_eval_case ADD COLUMN case_type varchar(16) NOT NULL DEFAULT ''NORMAL'' COMMENT ''用例类型：NORMAL/NO_ANSWER/FORBIDDEN/CHITCHAT''', 'SELECT 1');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @col_exists := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'knows_rag_eval_case' AND COLUMN_NAME = 'expected_doc_ids');
SET @ddl := IF(@col_exists = 0, 'ALTER TABLE knows_rag_eval_case ADD COLUMN expected_doc_ids varchar(255) DEFAULT NULL COMMENT ''期望命中的文档ID列表（逗号分隔）''', 'SELECT 1');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @col_exists := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'knows_rag_eval_case' AND COLUMN_NAME = 'expected_chunk_ids');
SET @ddl := IF(@col_exists = 0, 'ALTER TABLE knows_rag_eval_case ADD COLUMN expected_chunk_ids varchar(255) DEFAULT NULL COMMENT ''期望命中的切片ID列表（逗号分隔）''', 'SELECT 1');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @col_exists := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'knows_rag_eval_case' AND COLUMN_NAME = 'corpus_version');
SET @ddl := IF(@col_exists = 0, 'ALTER TABLE knows_rag_eval_case ADD COLUMN corpus_version varchar(32) NOT NULL DEFAULT '''' COMMENT ''固定评测语料版本''', 'SELECT 1');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 2.2 knows_rag_eval_report 补列
SET @col_exists := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'knows_rag_eval_report' AND COLUMN_NAME = 'recall_at_5');
SET @ddl := IF(@col_exists = 0, 'ALTER TABLE knows_rag_eval_report ADD COLUMN recall_at_5 decimal(6,4) DEFAULT NULL COMMENT ''Recall@5''', 'SELECT 1');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @col_exists := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'knows_rag_eval_report' AND COLUMN_NAME = 'recall_at_10');
SET @ddl := IF(@col_exists = 0, 'ALTER TABLE knows_rag_eval_report ADD COLUMN recall_at_10 decimal(6,4) DEFAULT NULL COMMENT ''Recall@10''', 'SELECT 1');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @col_exists := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'knows_rag_eval_report' AND COLUMN_NAME = 'mrr_at_10');
SET @ddl := IF(@col_exists = 0, 'ALTER TABLE knows_rag_eval_report ADD COLUMN mrr_at_10 decimal(6,4) DEFAULT NULL COMMENT ''MRR@10''', 'SELECT 1');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @col_exists := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'knows_rag_eval_report' AND COLUMN_NAME = 'ndcg_at_10');
SET @ddl := IF(@col_exists = 0, 'ALTER TABLE knows_rag_eval_report ADD COLUMN ndcg_at_10 decimal(6,4) DEFAULT NULL COMMENT ''nDCG@10''', 'SELECT 1');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @col_exists := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'knows_rag_eval_report' AND COLUMN_NAME = 'rerank_degrade_rate');
SET @ddl := IF(@col_exists = 0, 'ALTER TABLE knows_rag_eval_report ADD COLUMN rerank_degrade_rate decimal(6,4) DEFAULT NULL COMMENT ''重排降级率''', 'SELECT 1');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @col_exists := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'knows_rag_eval_report' AND COLUMN_NAME = 'no_answer_reject_rate');
SET @ddl := IF(@col_exists = 0, 'ALTER TABLE knows_rag_eval_report ADD COLUMN no_answer_reject_rate decimal(6,4) DEFAULT NULL COMMENT ''无答案拒答率''', 'SELECT 1');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @col_exists := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'knows_rag_eval_report' AND COLUMN_NAME = 'leak_rate');
SET @ddl := IF(@col_exists = 0, 'ALTER TABLE knows_rag_eval_report ADD COLUMN leak_rate decimal(6,4) DEFAULT NULL COMMENT ''越权泄漏率（门禁要求必须为0）''', 'SELECT 1');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @col_exists := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'knows_rag_eval_report' AND COLUMN_NAME = 'collection_name');
SET @ddl := IF(@col_exists = 0, 'ALTER TABLE knows_rag_eval_report ADD COLUMN collection_name varchar(64) DEFAULT '''' COMMENT ''评测集合名''', 'SELECT 1');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @col_exists := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'knows_rag_eval_report' AND COLUMN_NAME = 'embedding_model');
SET @ddl := IF(@col_exists = 0, 'ALTER TABLE knows_rag_eval_report ADD COLUMN embedding_model varchar(64) DEFAULT '''' COMMENT ''向量模型''', 'SELECT 1');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @col_exists := (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'knows_rag_eval_report' AND COLUMN_NAME = 'git_sha');
SET @ddl := IF(@col_exists = 0, 'ALTER TABLE knows_rag_eval_report ADD COLUMN git_sha varchar(64) DEFAULT '''' COMMENT ''代码提交SHA''', 'SELECT 1');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;


-- ################ PART 3/5 新增负例评测样本与 RAG 对账权限点（幂等） ################

-- 3.1 负例与闲聊基线样本（按 query_text 判不存在才插入）
set @has_no_ans := (select count(*) from knows_rag_eval_case where query_text = '火星轨道卫星2099年内部发射密级协议是什么');
insert into knows_rag_eval_case (query_text, expected_keyword, topic, case_type, corpus_version, status, del_flag, create_by)
select '火星轨道卫星2099年内部发射密级协议是什么', null, 'negative', 'NO_ANSWER', 'm2-v1', '0', '0', 'admin'
where @has_no_ans = 0;

set @has_chitchat := (select count(*) from knows_rag_eval_case where query_text = '今天天气真不错我们歇一会吧');
insert into knows_rag_eval_case (query_text, expected_keyword, topic, case_type, corpus_version, status, del_flag, create_by)
select '今天天气真不错我们歇一会吧', null, 'chitchat', 'CHITCHAT', 'm2-v1', '0', '0', 'admin'
where @has_chitchat = 0;

-- 3.2 RAG 对账运维权限点 knows:rag:reconcile（仅授予 role 1 / role 3）
set @has_rag_reconcile_perm := (select count(*) from sys_menu where perms = 'knows:rag:reconcile');

insert into sys_menu(menu_name, parent_id, order_num, path, component, is_frame, is_cache, menu_type, visible, status, perms, icon, create_by, create_time, remark)
select 'RAG索引对账', 2000, 92, '', null, 0, 0, 'F', '0', '0', 'knows:rag:reconcile', '', 'admin', sysdate(), 'M2 MySQL-Qdrant 向量对账运维权限（仅管理员/运营）'
where @has_rag_reconcile_perm = 0;

insert ignore into sys_role_menu(role_id, menu_id)
select 1, menu_id from sys_menu where perms = 'knows:rag:reconcile';

insert ignore into sys_role_menu(role_id, menu_id)
select 3, menu_id from sys_menu where perms = 'knows:rag:reconcile';


-- ################ PART 4/5 存量 knows_knowledge 幂等映射入新表 ################
-- 说明：仅将尚未映射（legacy_knowledge_id 不在 knows_knowledge_chunk 中）的启用存量行
--       建为 PENDING 切片，供管理端触发一次异步 RAG_REINDEX 写入 Qdrant；不改删旧表。

insert into knows_knowledge_document
    (owner_id, title, tags, source, is_public, career_id, source_object_key, source_storage_provider,
     source_file_name, source_file_type, source_file_size, source_file_hash, status, version,
     chunk_count, del_flag, create_by, create_time, remark)
select
    ifnull(k.user_id, 1),
    left(ifnull(k.title, '未命名知识'), 255),
    ifnull(k.tags, ''),
    ifnull(k.source, ''),
    ifnull(k.is_public, '0'),
    k.career_id,
    ifnull(k.source_object_key, ''),
    ifnull(k.source_storage_provider, ''),
    ifnull(k.source_file_name, ''),
    ifnull(k.source_file_type, ''),
    ifnull(k.source_file_size, 0),
    ifnull(k.source_file_hash, ''),
    'UPLOADED',
    1,
    1,
    '0',
    ifnull(k.create_by, 'migration'),
    ifnull(k.create_time, current_timestamp),
    concat('legacy_knowledge_id:', k.knowledge_id)
from knows_knowledge k
where k.del_flag = '0'
  and k.status = '0'
  and not exists (
      select 1 from knows_knowledge_chunk c where c.legacy_knowledge_id = k.knowledge_id
  )
  and not exists (
      select 1 from knows_knowledge_document d where d.remark = concat('legacy_knowledge_id:', k.knowledge_id)
  );

insert ignore into knows_knowledge_chunk
    (doc_id, legacy_knowledge_id, chunk_index, title, content, char_count, token_count,
     content_hash, status, del_flag, create_by, create_time)
select
    d.doc_id,
    k.knowledge_id,
    0,
    left(ifnull(k.title, ''), 255),
    ifnull(k.content, ''),
    char_length(ifnull(k.content, '')),
    greatest(1, floor(char_length(ifnull(k.content, '')) / 2)),
    sha2(ifnull(k.content, ''), 256),
    'PENDING',
    '0',
    ifnull(k.create_by, 'migration'),
    ifnull(k.create_time, current_timestamp)
from knows_knowledge k
join knows_knowledge_document d on d.remark = concat('legacy_knowledge_id:', k.knowledge_id)
where k.del_flag = '0'
  and k.status = '0';


-- ################ PART 5/5 执行后验证查询与回滚说明 ################
-- 验证查询（只读，人工核对）：
--   SHOW TABLES LIKE 'knows_knowledge_%';
--   SHOW TABLES LIKE 'knows_rag_collection_state';
--   SHOW INDEX FROM knows_knowledge_chunk WHERE Index_type = 'FULLTEXT';
--   SELECT collection_name, alias_name, is_active FROM knows_rag_collection_state;
--   SELECT menu_id, menu_name, perms FROM sys_menu WHERE perms = 'knows:rag:reconcile';
--
-- 回滚语句（删表属不可逆，仅确认无业务数据并人工审批后单独执行）：
--   DELETE FROM sys_role_menu WHERE menu_id IN (SELECT menu_id FROM sys_menu WHERE perms = 'knows:rag:reconcile');
--   DELETE FROM sys_menu WHERE perms = 'knows:rag:reconcile';
--   DROP TABLE IF EXISTS knows_knowledge_chunk;
--   DROP TABLE IF EXISTS knows_knowledge_document;
--   DROP TABLE IF EXISTS knows_rag_collection_state;
