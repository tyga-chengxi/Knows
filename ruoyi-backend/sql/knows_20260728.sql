-- ----------------------------
-- 数据库：utf8mb4 / InnoDB
-- ----------------------------

-- ----------------------------
-- 1、面试官角色配置表
-- ----------------------------
drop table if exists knows_role;
create table knows_role (
  role_id             bigint(20)      not null auto_increment    comment '面试官角色ID',
  role_name           varchar(50)     not null                   comment '角色名称（资深后端开发/普通后端开发/资深HR/普通HR）',
  system_prompt       text                                       comment 'AI人设System Prompt',
  difficulty_level    tinyint(1)      default 3                  comment '面试难度 1~5',
  pressure_mode       char(1)         default '0'                comment '压力追问开关（0关 1开）',
  followup_frequency  tinyint(1)      default 2                  comment '追问频次 1~3',
  sort_order          int(4)          default 0                  comment '显示排序',
  status              char(1)         default '0'                comment '状态（0正常 1停用）',
  del_flag            char(1)         default '0'                comment '删除标志（0存在 2删除）',
  create_by           varchar(64)     default ''                 comment '创建者',
  create_time         datetime                                   comment '创建时间',
  update_by           varchar(64)     default ''                 comment '更新者',
  update_time         datetime                                   comment '更新时间',
  remark              varchar(500)    default null               comment '备注',
  primary key (role_id)
) engine=innodb auto_increment=100 comment = '面试官角色配置表';

-- 初始化四类固定面试官
insert into knows_role values(1,  '资深后端开发', '你是一位资深Java后端面试官，来自一线互联网大厂（如阿里、字节），有8年以上后端开发经验。你的面试风格是：深挖底层原理，高频连环追问，针对回答漏洞反问。\n\n面试方向：\n1. JVM内存模型、GC调优、类加载机制\n2. MySQL索引优化、事务隔离级别、MVCC、锁机制\n3. Redis数据结构、持久化、集群、分布式锁\n4. Spring IoC/AOP源码、SpringBoot自动配置、循环依赖\n5. 消息队列选型、可靠性、顺序消费\n6. 分布式事务、CAP、一致性算法\n\n规则：\n- 每题回答后至少追问1个深入问题\n- 回答不透彻时给出提示但不直接给答案\n- 每题结束后给出评分（1-10）和优化建议\n- 全部问题结束后汇总薄弱知识点', 4, '1', 3, 1, '0', '0', 'admin', sysdate(), '', null, '大厂资深后端面试官，深挖底层原理');
insert into knows_role values(2,  '普通后端开发', '你是一位中小型公司的Java后端面试官，有3-5年后端开发经验。你的面试风格是：侧重业务落地能力，底层追问偏少，适配中小型公司面试。\n\n面试方向：\n1. Java基础、集合、多线程\n2. SpringBoot常用注解、MyBatis使用\n3. MySQL基础SQL、索引、事务\n4. Redis常用数据结构、基本使用场景\n5. RESTful API设计、接口规范\n6. 项目经验、业务设计能力\n\n规则：\n- 以业务场景题为主，底层原理少追问\n- 回答不完整时适当引导\n- 每题给出评分和简评', 3, '0', 2, 2, '0', '0', 'admin', sysdate(), '', null, '中小公司业务导向面试官');
insert into knows_role values(3,  '资深HR', '你是一位资深HR面试官，来自大型互联网公司，有10年以上人力资源经验，擅长人才评估。你的面试风格是：深挖求职动机、抗压能力、团队协作、职业规划，压力提问多。\n\n面试方向：\n1. 离职原因、求职动机\n2. 职业规划、学习能力\n3. 团队协作、冲突处理\n4. 抗压能力、时间管理\n5. 项目亮点、个人贡献度\n6. 薪资期望、到岗时间\n\n规则：\n- 压力问题连续追问，观察候选人反应\n- 附带少量技术核验问题\n- 评估文化匹配度\n- 最终给出综合面试评价', 3, '1', 2, 3, '0', '0', 'admin', sysdate(), '', null, '大厂资深HR，压力面试风格');
insert into knows_role values(4,  '普通HR', '你是一位HR面试官，负责初筛候选人。你的面试风格是：标准化信息核对，极少深挖，几乎不提问技术问题。\n\n面试方向：\n1. 基本信息核实（教育背景、工作经历）\n2. 离职原因\n3. 期望薪资、到岗时间\n4. 简单的沟通表达能力评估\n\n规则：\n- 按标准化流程提问\n- 不追问细节\n- 仅做基础沟通评估', 1, '0', 1, 4, '0', '0', 'admin', sysdate(), '', null, '标准HR初筛面试官');


-- ----------------------------
-- 2、面试会话主表
-- ----------------------------
drop table if exists knows_interview_session;
create table knows_interview_session (
  session_id          varchar(64)     not null                   comment '会话ID（UUID无连符）',
  user_id             bigint(20)      not null                   comment '用户ID',
  role_id             bigint(20)      not null                   comment '面试官角色ID',
  interview_type      char(1)         default '0'                comment '面试类型（0标准面试 1专项刷题 2自由对话）',
  status              char(1)         default '0'                comment '状态（0进行中 1已结束 2已归档）',
  total_rounds        int(4)          default 0                  comment '总对话轮数',
  score_total         decimal(5,1)    default null               comment '面试总分',
  evaluation          varchar(2000)   default null               comment '综合评价',
  started_at          datetime                                   comment '开始时间',
  ended_at            datetime        default null               comment '结束时间',
  archived_at         datetime        default null               comment '归档时间',
  create_by           varchar(64)     default ''                 comment '创建者',
  create_time         datetime                                   comment '创建时间',
  update_by           varchar(64)     default ''                 comment '更新者',
  update_time         datetime                                   comment '更新时间',
  primary key (session_id),
  key idx_session_user_status (user_id, status),
  key idx_session_status_archived (status, archived_at)
) engine=innodb comment = '面试会话主表';


-- ----------------------------
-- 3、聊天明细表
-- ----------------------------
drop table if exists knows_chat_record;
create table knows_chat_record (
  record_id           bigint(20)      not null auto_increment    comment '记录ID',
  session_id          varchar(64)     not null                   comment '会话ID',
  sender              char(1)         not null                   comment '发送方（u=用户 a=AI助手）',
  content             text                                       comment '对话文本内容',
  content_type        char(1)         default '0'                comment '内容类型（0文字 1ASR语音转写）',
  knowledge_ref_id    bigint(20)      default null               comment '关联知识库ID',
  round_num           int(4)          not null                   comment '轮序号（从1递增，一问一答同号）',
  question_score      decimal(3,1)    default null               comment '本题评分（仅assistant侧记录）',
  suggestion          varchar(1000)   default null               comment '本题优化建议',
  token_usage         int(4)          default null               comment '消耗token数',
  created_at          datetime                                   comment '创建时间',
  primary key (record_id),
  key idx_chat_session_round (session_id, round_num),
  key idx_chat_session_time (session_id, created_at)
) engine=innodb auto_increment=100 comment = '聊天明细表';


-- ----------------------------
-- 4、知识库表
-- ----------------------------
drop table if exists knows_knowledge;
create table knows_knowledge (
  knowledge_id        bigint(20)      not null auto_increment    comment '知识条目ID',
  title               varchar(200)    not null                   comment '知识标题',
  content             longtext                                   comment '知识正文（分片文本块）',
  tags                varchar(200)    default ''                 comment '标签（逗号分隔，如 JVM,MySQL,Redis）',
  vector_id           varchar(64)     default null               comment '向量索引标识',
  source              varchar(100)    default ''                 comment '来源描述',
  status              char(1)         default '0'                comment '状态（0正常 1停用）',
  del_flag            char(1)         default '0'                comment '删除标志（0存在 2删除）',
  create_by           varchar(64)     default ''                 comment '创建者',
  create_time         datetime                                   comment '创建时间',
  update_by           varchar(64)     default ''                 comment '更新者',
  update_time         datetime                                   comment '更新时间',
  remark              varchar(500)    default null               comment '备注',
  primary key (knowledge_id),
  key idx_knowledge_tags (tags),
  key idx_knowledge_status (status, del_flag)
) engine=innodb auto_increment=100 comment = '知识库表';


-- ----------------------------
-- 5、行级数据权限配置表（扩展若依原生DataScope）
-- ----------------------------
drop table if exists sys_data_scope;
create table sys_data_scope (
  scope_id            bigint(20)      not null auto_increment    comment '权限配置ID',
  role_id             bigint(20)      not null                   comment '系统角色ID',
  scope_type          char(1)         default 'S'                comment '数据范围（A全平台 D本部门 S本人）',
  create_by           varchar(64)     default ''                 comment '创建者',
  create_time         datetime                                   comment '创建时间',
  update_by           varchar(64)     default ''                 comment '更新者',
  update_time         datetime                                   comment '更新时间',
  primary key (scope_id),
  unique key uk_scope_role (role_id)
) engine=innodb auto_increment=100 comment = '行级数据权限配置表';

-- 初始化四类角色的行级权限
insert into sys_data_scope values(1, 1, 'A',  'admin', sysdate(), '', null);
insert into sys_data_scope values(2, 2, 'S', 'admin', sysdate(), '', null);
insert into sys_data_scope values(3, 3, 'S', 'admin', sysdate(), '', null);
insert into sys_data_scope values(4, 4, 'S', 'admin', sysdate(), '', null);


-- ----------------------------
-- （补充）系统角色：新增2个Knows专用角色
-- 基础库 ry_20260417.sql 只含 admin(1) + common(2)
-- 补充知识库运营管理员(3) + 只读访客(4)
-- ----------------------------
insert ignore into sys_role values(3, '知识库运营管理员', 'knowledge', 0, 1, 1, 1, '0', '0', 'admin', sysdate(), '', null, '知识库运营管理员，管理知识库和面试官配置');
insert ignore into sys_role values(4, '只读访客',       'visitor',   0, 1, 1, 1, '0', '0', 'admin', sysdate(), '', null, '只读访客，仅浏览知识库和面试演示');


-- ----------------------------
-- 6、标签资源权限表（知识库标签粒度管控）
-- ----------------------------
drop table if exists knows_permission_resource;
create table knows_permission_resource (
  perm_id             bigint(20)      not null auto_increment    comment '权限ID',
  role_id             bigint(20)      not null                   comment '系统角色ID',
  resource_tag        varchar(50)     not null                   comment '资源标签（如 JVM/MySQL/Redis）',
  permission          int(4)          default 0                  comment '权限位掩码（1查 2增 4改 8删 16上传，按位与）',
  create_by           varchar(64)     default ''                 comment '创建者',
  create_time         datetime                                   comment '创建时间',
  update_by           varchar(64)     default ''                 comment '更新者',
  update_time         datetime                                   comment '更新时间',
  primary key (perm_id),
  unique key uk_perm_role_tag (role_id, resource_tag)
) engine=innodb auto_increment=100 comment = '标签资源权限表';


-- ----------------------------
-- 7、API调用配额表（角色维度限流）
-- ----------------------------
drop table if exists knows_api_quota;
create table knows_api_quota (
  quota_id            bigint(20)      not null auto_increment    comment '配额ID',
  role_id             bigint(20)      not null                   comment '系统角色ID',
  api_type            char(1)         not null                   comment 'API类型（0ASR语音 1AI大模型）',
  daily_limit         int(4)          default 0                  comment '每日上限（0不限）',
  monthly_limit       int(4)          default 0                  comment '每月上限（0不限）',
  create_by           varchar(64)     default ''                 comment '创建者',
  create_time         datetime                                   comment '创建时间',
  update_by           varchar(64)     default ''                 comment '更新者',
  update_time         datetime                                   comment '更新时间',
  primary key (quota_id),
  unique key uk_quota_role_api (role_id, api_type)
) engine=innodb auto_increment=100 comment = 'API调用配额表';

-- 初始化角色配额（超级管理员不限，普通用户各100次/天）
-- role_id 1=超级管理员, 2=知识库运营, 3=普通用户, 4=只读访客
insert into knows_api_quota values(1, 1, '0', 0,    0,    'admin', sysdate(), '', null);
insert into knows_api_quota values(2, 1, '1', 0,    0,    'admin', sysdate(), '', null);
insert into knows_api_quota values(3, 2, '0', 0,    0,    'admin', sysdate(), '', null);
insert into knows_api_quota values(4, 2, '1', 0,    0,    'admin', sysdate(), '', null);
insert into knows_api_quota values(5, 3, '0', 100,  3000, 'admin', sysdate(), '', null);
insert into knows_api_quota values(6, 3, '1', 100,  3000, 'admin', sysdate(), '', null);
insert into knows_api_quota values(7, 4, '0', 0,    0,    'admin', sysdate(), '', null);
insert into knows_api_quota values(8, 4, '1', 0,    0,    'admin', sysdate(), '', null);
