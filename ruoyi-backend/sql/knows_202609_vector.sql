-- =============================================================
-- Knows RAG 向量检索升级（方案A）向量索引表
-- 生成日期：2026-09-01
-- 状态：待人工验证（规范：数据库改动仅出 SQL，由人工执行验证）
-- 说明：knows_knowledge 已有各分片块行（每条知识块一行），本表为其按行存一条向量，
--       与主表 knowledge_id 一一对应。文本切块、归属过滤均在主表分片行上完成，
--       本表仅承载二进制向量，避免把 4KB/行 的向量并入 longtext 主表拖慢列表/召回载入。
-- =============================================================
create table if not exists knows_knowledge_vector (
  knowledge_id bigint(20)  not null comment '知识条目ID（分片行，关联 knows_knowledge.knowledge_id）',
  embedding    longblob    not null comment 'text-embedding-v3 float32 向量（写入时已 L2 归一化为单位向量，小端序，4*维度字节）',
  create_time  datetime    default null comment '索引创建时间',
  update_time  datetime    default null comment '索引更新时间',
  primary key (knowledge_id)
) engine=innodb default charset=utf8mb4 comment='知识向量索引表（方案A：库内向量 + 内存余弦）';

-- 验证（人工执行后核对）：
--   select count(*) from knows_knowledge_vector;                      -- 应与活跃知识块行数接近
--   select count(*) from knows_knowledge where status='0';            -- 存量待回填的块行数
-- 存量回填：后端启动并配置好 embedding 后，调 POST /knows/knowledge/reindexVector（需 knows:knowledge:edit 权限）。
