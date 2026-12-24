-- ============================================================
-- Knows Agent 能力升级脚本（待人工验证，不实际连库）
-- 内容：
--   PART 1  knows_chat_record 补 5 列：意图路由与检索指标
--   PART 2  knows_user_memory 长期记忆表（分层记忆的长期层）
--   PART 3  knows_rag_eval_case 检索评测集（42 条种子）+ knows_rag_eval_report 评测报表
--   PART 4  检索评测入口的按钮权限 + 角色授权
--   PART 5  执行后验证 SQL
-- 幂等：补列逐列判断存在则跳过；建表 if not exists；种子按 query_text 业务键守卫；授权 insert ignore
-- 用法：整段一次执行（set/prepare/execute 需同一会话内连续执行）
-- 日期：2026-09-16
-- ============================================================


-- ################ PART 1/5 聊天记录补指标列（幂等） ################
-- 说明：
--   intent        意图标签（ANSWER/SKIP/REASK/HINT/END/CHITCHAT），仅用户行；NULL=改造前历史数据
--   intent_ms     意图判定耗时（规则命中/长度放电为 0，>0 即真正调用了分类模型）
--   retrieve_ms   检索耗时（候选加载+向量化+粗排）
--   rerank_ms     重排耗时（未走重排为 NULL）
--   retrieval_hit 是否命中知识库（0/1；NULL=本轮未检索）
set @db = database();

set @ddl = if((select count(*) from information_schema.columns where table_schema=@db and table_name='knows_chat_record' and column_name='intent')=0,
  'alter table knows_chat_record add column intent varchar(16) null comment ''意图标签（ANSWER/SKIP/REASK/HINT/END/CHITCHAT；NULL=未分类）''', 'select ''skip intent''');
prepare st from @ddl; execute st; deallocate prepare st;

set @ddl = if((select count(*) from information_schema.columns where table_schema=@db and table_name='knows_chat_record' and column_name='intent_ms')=0,
  'alter table knows_chat_record add column intent_ms int(11) null comment ''意图判定耗时(ms；规则/长度放电为0)''', 'select ''skip intent_ms''');
prepare st from @ddl; execute st; deallocate prepare st;

set @ddl = if((select count(*) from information_schema.columns where table_schema=@db and table_name='knows_chat_record' and column_name='retrieve_ms')=0,
  'alter table knows_chat_record add column retrieve_ms int(11) null comment ''检索耗时(ms)''', 'select ''skip retrieve_ms''');
prepare st from @ddl; execute st; deallocate prepare st;

set @ddl = if((select count(*) from information_schema.columns where table_schema=@db and table_name='knows_chat_record' and column_name='rerank_ms')=0,
  'alter table knows_chat_record add column rerank_ms int(11) null comment ''重排耗时(ms；未重排为NULL)''', 'select ''skip rerank_ms''');
prepare st from @ddl; execute st; deallocate prepare st;

set @ddl = if((select count(*) from information_schema.columns where table_schema=@db and table_name='knows_chat_record' and column_name='retrieval_hit')=0,
  'alter table knows_chat_record add column retrieval_hit tinyint(1) null comment ''是否命中知识库(0否 1是；NULL=未检索)''', 'select ''skip retrieval_hit''');
prepare st from @ddl; execute st; deallocate prepare st;


-- ################ PART 1.1 会话表补长期记忆快照列（幂等） ################
-- 为什么快照而不是每轮实时查：记忆段要在每轮 Prompt 里出现，若每轮都查库并回写 hit_count，
-- 会把"注入次数"变成写放大来源（每轮 6 行写入）。改为创建会话时取一次、随会话快照走，
-- 与 resume_summary 的既有做法一致（异步线程只读快照，不碰 SecurityUtils）。
set @ddl = if((select count(*) from information_schema.columns where table_schema=@db and table_name='knows_interview_session' and column_name='memory_snippet')=0,
  'alter table knows_interview_session add column memory_snippet varchar(1000) null comment ''长期记忆段（快照，创建会话时生成）''', 'select ''skip memory_snippet''');
prepare st from @ddl; execute st; deallocate prepare st;


-- ################ PART 2/5 长期记忆表（分层记忆） ################
-- 短期记忆 = knows_chat_record + token 预算截断；长期记忆 = 本表（薄弱点/技能画像/偏好）
-- 写入来源三处：复盘总结(0) / 简历分析技能标签(1) / 周报薄弱点(2)
-- 唯一键 (user_id, career_id, memory_type, content_hash) 保证同一条记忆不重复沉淀
-- ============================================================
create table if not exists knows_user_memory (
  memory_id           bigint(20)      not null auto_increment    comment '记忆ID',
  user_id             bigint(20)      not null                   comment '归属用户ID',
  career_id           bigint(20)      default null               comment '职业方向ID（NULL=通用记忆）',
  memory_type         char(1)         default '0'                comment '记忆类型（0薄弱点 1技能 2偏好）',
  content             varchar(500)    not null                   comment '记忆内容（一条一个要点，短句）',
  content_hash        char(32)        not null                   comment '内容指纹（md5，用于去重）',
  source_type         char(1)         default '0'                comment '来源（0复盘总结 1简历分析 2周报）',
  source_id           varchar(64)     default null               comment '来源业务ID（sessionId/analysisId/reportId）',
  hit_count           int(11)         default 0                  comment '被注入Prompt次数',
  last_hit_at         datetime        default null               comment '最近一次被使用时间',
  status              char(1)         default '0'                comment '状态（0正常 1停用）',
  del_flag            char(1)         default '0'                comment '删除标志（0存在 2删除）',
  create_by           varchar(64)     default ''                 comment '创建者',
  create_time         datetime                                   comment '创建时间',
  update_by           varchar(64)     default ''                 comment '更新者',
  update_time         datetime                                   comment '更新时间',
  remark              varchar(500)    default null               comment '备注',
  primary key (memory_id),
  unique key uk_um_dedup (user_id, career_id, memory_type, content_hash),
  key idx_um_pick (user_id, status, memory_type)
) engine=innodb auto_increment=100 comment = '用户长期记忆表（薄弱点/技能画像）';


-- ################ PART 3/5 检索评测集与报表 ################
-- ============================================================
-- ① 评测用例：一条 query + 期望命中的知识（二选一标注）
--    expected_knowledge_id：精确标注（人工看过知识库后填，最准）
--    expected_keyword    ：弱标注（命中片段文本包含该关键词即算命中），便于无需知道库内ID即可建集
--    判定优先级：有 id 用 id，无 id 用 keyword，两者都空 → 记为 INVALID 不参与指标
-- ============================================================
create table if not exists knows_rag_eval_case (
  case_id               bigint(20)      not null auto_increment  comment '用例ID',
  query_text            varchar(500)    not null                 comment '查询语句（模拟候选人提问）',
  expected_knowledge_id bigint(20)      default null             comment '期望命中的知识ID（精确标注）',
  expected_keyword      varchar(100)    default null             comment '期望命中的关键词（弱标注）',
  career_id             bigint(20)      default null             comment '职业方向过滤（NULL=不过滤）',
  topic                 varchar(50)     default ''               comment '主题分组（便于按主题看召回缺口）',
  status                char(1)         default '0'              comment '状态（0启用 1停用）',
  del_flag              char(1)         default '0'              comment '删除标志（0存在 2删除）',
  create_by             varchar(64)     default ''               comment '创建者',
  create_time           datetime                                 comment '创建时间',
  update_by             varchar(64)     default ''               comment '更新者',
  update_time           datetime                                 comment '更新时间',
  remark                varchar(500)    default null             comment '备注',
  primary key (case_id),
  key idx_rec_status (status, del_flag)
) engine=innodb auto_increment=100 comment = 'RAG检索评测用例表';

-- ============================================================
-- ② 评测报表：每次运行一行，用于「改前/改后」对照
-- ============================================================
create table if not exists knows_rag_eval_report (
  report_id       bigint(20)      not null auto_increment    comment '报表ID',
  run_at          datetime        not null                   comment '运行时间',
  top_n           int(11)         default 3                  comment '评测取前N条',
  candidate_limit int(11)         default 200                comment '候选窗口（<=0 表示不限，用于复现改造前行为）',
  use_rerank      tinyint(1)      default 0                  comment '是否启用重排',
  case_total      int(11)         default 0                  comment '参与评测用例数',
  case_invalid    int(11)         default 0                  comment '无效用例数（未标注期望）',
  hit_at_1        decimal(5,4)    default 0                  comment 'Top1命中率',
  recall_at_n     decimal(5,4)    default 0                  comment 'TopN命中率（召回率）',
  mrr             decimal(5,4)    default 0                  comment '平均倒数排名',
  avg_ms          decimal(8,2)    default 0                  comment '平均检索耗时(ms)',
  p95_ms          int(11)         default 0                  comment 'P95检索耗时(ms)',
  detail_json     longtext                                   comment '逐用例明细（query/是否命中/命中rank/Top1标题）',
  operator        varchar(64)     default ''                 comment '执行人',
  remark          varchar(500)    default null               comment '备注',
  primary key (report_id),
  key idx_rer_run (run_at)
) engine=innodb auto_increment=100 comment = 'RAG检索评测报表';

-- ============================================================
-- ③ 评测集种子（42 条，覆盖 8 个主题方向）
--    注意：expected_keyword 是**弱标注**，请按你实际知识库的主题做一次校准
--          （跑一次评测看 miss 明细：若某主题你库里本来就没有资料，属于覆盖缺口，
--            要么补知识、要么把该用例 status 置 1 停用，否则会持续拉低召回率）
-- ============================================================
insert into knows_rag_eval_case(query_text, expected_keyword, career_id, topic, status, create_by, create_time, remark)
select t.query_text, t.expected_keyword, null, t.topic, '0', 'admin', sysdate(), t.remark
from (
    -- JVM（6）
    select 'JVM 的内存区域是怎么划分的' query_text, 'JVM' expected_keyword, 'JVM' topic, '内存模型' remark union all
    select '新生代和老年代的垃圾回收算法有什么区别', 'GC', 'JVM', '分代回收' union all
    select 'CMS 和 G1 收集器的区别和适用场景', 'G1', 'JVM', '收集器选型' union all
    select '什么情况下对象会进入老年代', '老年代', 'JVM', '对象晋升' union all
    select '类加载过程分为哪几个阶段', '类加载', 'JVM', '类加载机制' union all
    select '线上排查 GC 频繁有哪些手段', 'GC', 'JVM', '问题排查' union all
    -- Java 并发（6）
    select '线程池的核心参数有哪些，任务提交后怎么流转', '线程池', '并发', '线程池原理' union all
    select '线程池队列满了之后的拒绝策略有哪些', '拒绝策略', '并发', '拒绝策略' union all
    select 'synchronized 和 ReentrantLock 的区别', 'synchronized', '并发', '锁对比' union all
    select 'volatile 是怎么保证可见性和有序性的', 'volatile', '并发', '内存可见性' union all
    select 'AQS 的原理是什么，哪些工具类基于它实现', 'AQS', '并发', '同步器' union all
    select 'CAS 的 ABA 问题怎么解决', 'CAS', '并发', '无锁编程' union all
    -- MySQL（6）
    select '为什么 MySQL 索引用 B+ 树而不是 B 树', '索引', 'MySQL', '索引结构' union all
    select '什么是回表，怎么用覆盖索引优化', '回表', 'MySQL', '索引优化' union all
    select '事务的隔离级别有哪些，分别解决什么问题', '隔离级别', 'MySQL', '事务隔离' union all
    select 'MVCC 是怎么实现的', 'MVCC', 'MySQL', '并发控制' union all
    select 'MySQL 的锁有哪些，什么情况会死锁', '死锁', 'MySQL', '锁机制' union all
    select 'explain 里哪些字段最需要关注', 'explain', 'MySQL', '执行计划' union all
    -- Redis（6）
    select '缓存穿透、击穿、雪崩分别是什么，怎么解决', '缓存', 'Redis', '缓存问题' union all
    select 'Redis 分布式锁怎么实现，有什么坑', '分布式锁', 'Redis', '分布式锁' union all
    select 'Redis 的持久化机制 RDB 和 AOF 怎么选', 'AOF', 'Redis', '持久化' union all
    select 'Redis 主从复制和哨兵的工作原理', '哨兵', 'Redis', '高可用' union all
    select 'Redis 大 key 有什么危害怎么排查', '大key', 'Redis', '性能治理' union all
    select 'Redis 的过期删除策略和内存淘汰策略', '淘汰策略', 'Redis', '内存管理' union all
    -- Spring（6）
    select 'Spring IOC 容器的启动流程', 'IOC', 'Spring', '容器原理' union all
    select 'AOP 的实现原理，JDK 动态代理和 CGLIB 的区别', 'AOP', 'Spring', 'AOP原理' union all
    select 'Spring 事务的传播行为有哪些', '传播', 'Spring', '事务管理' union all
    select 'Spring 怎么解决循环依赖', '循环依赖', 'Spring', '依赖注入' union all
    select 'Spring Boot 自动配置的原理', '自动配置', 'Spring', 'Boot原理' union all
    select 'Spring 事务失效的常见场景', '事务失效', 'Spring', '踩坑场景' union all
    -- 网络与操作系统（4）
    select 'TCP 三次握手和四次挥手的过程', 'TCP', '网络', '连接管理' union all
    select 'IO 多路复用的 select、poll、epoll 有什么区别', 'epoll', '网络', 'IO模型' union all
    select 'HTTP 和 HTTPS 的区别，TLS 握手做了什么', 'HTTPS', '网络', '传输安全' union all
    select '从浏览器输入 URL 到页面展示发生了什么', 'DNS', '网络', '请求链路' union all
    -- 数据结构与算法（4）
    select 'HashMap 的扩容机制和线程安全问题', 'HashMap', '算法', '哈希表' union all
    select '常见排序算法的时间复杂度和稳定性对比', '排序', '算法', '排序算法' union all
    select '动态规划解题的一般思路是什么', '动态规划', '算法', '算法思想' union all
    select '快排和归并的区别，各自适用场景', '快排', '算法', '分治' union all
    -- 项目与软技能（4）
    select '介绍一个你最有成就感的项目，难点是什么', '项目', '综合', '项目介绍' union all
    select '项目里遇到的最大的技术挑战是怎么解决的', '难点', '综合', '问题解决' union all
    select '你的职业规划是什么', '规划', '综合', '职业规划' union all
    select '你还有什么想问我的吗', '反问', '综合', '面试反问'
) t
left join knows_rag_eval_case c on c.query_text = t.query_text
where c.case_id is null;


-- ################ PART 4/5 检索评测入口按钮权限 ################
-- 挂在「知识库管理」菜单下（评测针对知识库检索质量，与 reindexVector 同属运维动作）
-- ============================================================
set @m_knowledge = (select menu_id from sys_menu where parent_id = 2000 and path = 'knowledge');

-- ⚠️ 守卫不用「insert into sys_menu ... left join sys_menu」（同表 INSERT...SELECT 会加锁，
--    客户端把整个文件放一个事务里执行时易报 Lock wait timeout）。改为先查存在性到变量再插入。
set @has_rag_btns = (select count(*) from sys_menu where parent_id = @m_knowledge and perms like 'knows:rag:%');
insert into sys_menu(menu_name, parent_id, order_num, path, component, is_frame, is_cache, menu_type, visible, status, perms, icon, create_by, create_time, remark)
select b.menu_name, @m_knowledge, b.order_num, '', null, 0, 0, 'F', '0', '0', b.perms, '', 'admin', sysdate(), ''
from (
    select '检索评测' menu_name, 9 order_num, 'knows:rag:eval' perms union all
    select '评测报表', 10, 'knows:rag:report'
) b
where @has_rag_btns = 0 and @m_knowledge is not null;

-- 角色授权：role3 知识库运营管理员（全量）；role5 普通求职用户不开放（属运维能力）
insert ignore into sys_role_menu(role_id, menu_id)
select 3, menu_id from sys_menu
where parent_id = @m_knowledge and perms in ('knows:rag:eval', 'knows:rag:report');


-- ################ PART 5/5 执行后验证 ################
-- 1) 聊天记录补列（预期 5 行）
--    SELECT column_name, column_type FROM information_schema.columns
--    WHERE table_schema=DATABASE() AND table_name='knows_chat_record'
--      AND column_name IN ('intent','intent_ms','retrieve_ms','rerank_ms','retrieval_hit');
--
-- 2) 新表（预期 3 行）
--    SELECT table_name, table_comment FROM information_schema.tables
--    WHERE table_schema=DATABASE()
--      AND table_name IN ('knows_user_memory','knows_rag_eval_case','knows_rag_eval_report');
--
-- 3) 评测集种子（预期 42；重复执行后仍为 42，验证幂等）
--    SELECT COUNT(*) FROM knows_rag_eval_case WHERE del_flag='0';
--    SELECT topic, COUNT(*) FROM knows_rag_eval_case WHERE del_flag='0' GROUP BY topic;
--
-- 4) 按钮权限（预期 2 行）
--    SELECT menu_id, menu_name, perms FROM sys_menu WHERE perms IN ('knows:rag:eval','knows:rag:report');
--
-- 5) 执行评测后看报表（预期至少 1 行；use_rerank=0 为基线、=1 为改造后）
--    SELECT report_id, run_at, top_n, candidate_limit, use_rerank, case_total,
--           hit_at_1, recall_at_n, mrr, avg_ms, p95_ms FROM knows_rag_eval_report ORDER BY report_id DESC;
-- ============================================================
