-- ============================================================
-- Knows 秋招AI面试助手 服务器部署脚本（全新空库一次性执行）
-- 内容：若依基础库 + 定时任务 + Knows 业务表/种子/菜单/配置
-- 注意：含 drop table，仅限全新空库；执行前勿连接已有数据的库
-- 执行：source 本文件（UTF-8）；需先建好数据库、设置好字符集 utf8mb4
-- 日期：2026-08-25
-- ============================================================

-- ################ PART 1/6 若依基础库 ry_20260417.sql ################
-- ----------------------------
-- 1、部门表
-- ----------------------------
drop table if exists sys_dept;
create table sys_dept (
  dept_id           bigint(20)      not null auto_increment    comment '部门id',
  parent_id         bigint(20)      default 0                  comment '父部门id',
  ancestors         varchar(50)     default ''                 comment '祖级列表',
  dept_name         varchar(30)     default ''                 comment '部门名称',
  order_num         int(4)          default 0                  comment '显示顺序',
  leader            varchar(20)     default null               comment '负责人',
  phone             varchar(11)     default null               comment '联系电话',
  email             varchar(50)     default null               comment '邮箱',
  status            char(1)         default '0'                comment '部门状态（0正常 1停用）',
  del_flag          char(1)         default '0'                comment '删除标志（0代表存在 2代表删除）',
  create_by         varchar(64)     default ''                 comment '创建者',
  create_time 	    datetime                                   comment '创建时间',
  update_by         varchar(64)     default ''                 comment '更新者',
  update_time       datetime                                   comment '更新时间',
  primary key (dept_id)
) engine=innodb auto_increment=200 comment = '部门表';

-- ----------------------------
-- 初始化-部门表数据
-- ----------------------------
insert into sys_dept values(100,  0,   '0',          '若依科技',   0, '若依', '15888888888', 'ry@qq.com', '0', '0', 'admin', sysdate(), '', null);
insert into sys_dept values(101,  100, '0,100',      '深圳总公司', 1, '若依', '15888888888', 'ry@qq.com', '0', '0', 'admin', sysdate(), '', null);
insert into sys_dept values(102,  100, '0,100',      '长沙分公司', 2, '若依', '15888888888', 'ry@qq.com', '0', '0', 'admin', sysdate(), '', null);
insert into sys_dept values(103,  101, '0,100,101',  '研发部门',   1, '若依', '15888888888', 'ry@qq.com', '0', '0', 'admin', sysdate(), '', null);
insert into sys_dept values(104,  101, '0,100,101',  '市场部门',   2, '若依', '15888888888', 'ry@qq.com', '0', '0', 'admin', sysdate(), '', null);
insert into sys_dept values(105,  101, '0,100,101',  '测试部门',   3, '若依', '15888888888', 'ry@qq.com', '0', '0', 'admin', sysdate(), '', null);
insert into sys_dept values(106,  101, '0,100,101',  '财务部门',   4, '若依', '15888888888', 'ry@qq.com', '0', '0', 'admin', sysdate(), '', null);
insert into sys_dept values(107,  101, '0,100,101',  '运维部门',   5, '若依', '15888888888', 'ry@qq.com', '0', '0', 'admin', sysdate(), '', null);
insert into sys_dept values(108,  102, '0,100,102',  '市场部门',   1, '若依', '15888888888', 'ry@qq.com', '0', '0', 'admin', sysdate(), '', null);
insert into sys_dept values(109,  102, '0,100,102',  '财务部门',   2, '若依', '15888888888', 'ry@qq.com', '0', '0', 'admin', sysdate(), '', null);


-- ----------------------------
-- 2、用户信息表
-- ----------------------------
drop table if exists sys_user;
create table sys_user (
  user_id           bigint(20)      not null auto_increment    comment '用户ID',
  dept_id           bigint(20)      default null               comment '部门ID',
  user_name         varchar(30)     not null                   comment '用户账号',
  nick_name         varchar(30)     not null                   comment '用户昵称',
  user_type         varchar(2)      default '00'               comment '用户类型（00系统用户）',
  email             varchar(50)     default ''                 comment '用户邮箱',
  phonenumber       varchar(11)     default ''                 comment '手机号码',
  sex               char(1)         default '0'                comment '用户性别（0男 1女 2未知）',
  avatar            varchar(100)    default ''                 comment '头像地址',
  password          varchar(100)    default ''                 comment '密码',
  status            char(1)         default '0'                comment '账号状态（0正常 1停用）',
  del_flag          char(1)         default '0'                comment '删除标志（0代表存在 2代表删除）',
  login_ip          varchar(128)    default ''                 comment '最后登录IP',
  login_date        datetime                                   comment '最后登录时间',
  pwd_update_date   datetime                                   comment '密码最后更新时间',
  create_by         varchar(64)     default ''                 comment '创建者',
  create_time       datetime                                   comment '创建时间',
  update_by         varchar(64)     default ''                 comment '更新者',
  update_time       datetime                                   comment '更新时间',
  remark            varchar(500)    default null               comment '备注',
  primary key (user_id)
) engine=innodb auto_increment=100 comment = '用户信息表';

-- ----------------------------
-- 初始化-用户信息表数据
-- ----------------------------
insert into sys_user values(1,  103, 'admin', '若依', '00', 'ry@163.com', '15888888888', '1', '', '$2a$10$7JB720yubVSZvUI0rEqK/.VqGOZTH.ulu33dHOiBE8ByOhJIrdAu2', '0', '0', '127.0.0.1', sysdate(), sysdate(), 'admin', sysdate(), '', null, '管理员');
insert into sys_user values(2,  105, 'ry',    '若依', '00', 'ry@qq.com',  '15666666666', '1', '', '$2a$10$7JB720yubVSZvUI0rEqK/.VqGOZTH.ulu33dHOiBE8ByOhJIrdAu2', '0', '0', '127.0.0.1', sysdate(), sysdate(), 'admin', sysdate(), '', null, '测试员');


-- ----------------------------
-- 3、岗位信息表
-- ----------------------------
drop table if exists sys_post;
create table sys_post
(
  post_id       bigint(20)      not null auto_increment    comment '岗位ID',
  post_code     varchar(64)     not null                   comment '岗位编码',
  post_name     varchar(50)     not null                   comment '岗位名称',
  post_sort     int(4)          not null                   comment '显示顺序',
  status        char(1)         not null                   comment '状态（0正常 1停用）',
  create_by     varchar(64)     default ''                 comment '创建者',
  create_time   datetime                                   comment '创建时间',
  update_by     varchar(64)     default ''			       comment '更新者',
  update_time   datetime                                   comment '更新时间',
  remark        varchar(500)    default null               comment '备注',
  primary key (post_id)
) engine=innodb comment = '岗位信息表';

-- ----------------------------
-- 初始化-岗位信息表数据
-- ----------------------------
insert into sys_post values(1, 'ceo',  '董事长',    1, '0', 'admin', sysdate(), '', null, '');
insert into sys_post values(2, 'se',   '项目经理',  2, '0', 'admin', sysdate(), '', null, '');
insert into sys_post values(3, 'hr',   '人力资源',  3, '0', 'admin', sysdate(), '', null, '');
insert into sys_post values(4, 'user', '普通员工',  4, '0', 'admin', sysdate(), '', null, '');


-- ----------------------------
-- 4、角色信息表
-- ----------------------------
drop table if exists sys_role;
create table sys_role (
  role_id              bigint(20)      not null auto_increment    comment '角色ID',
  role_name            varchar(30)     not null                   comment '角色名称',
  role_key             varchar(100)    not null                   comment '角色权限字符串',
  role_sort            int(4)          not null                   comment '显示顺序',
  data_scope           char(1)         default '1'                comment '数据范围（1：全部数据权限 2：自定数据权限 3：本部门数据权限 4：本部门及以下数据权限）',
  menu_check_strictly  tinyint(1)      default 1                  comment '菜单树选择项是否关联显示',
  dept_check_strictly  tinyint(1)      default 1                  comment '部门树选择项是否关联显示',
  status               char(1)         not null                   comment '角色状态（0正常 1停用）',
  del_flag             char(1)         default '0'                comment '删除标志（0代表存在 2代表删除）',
  create_by            varchar(64)     default ''                 comment '创建者',
  create_time          datetime                                   comment '创建时间',
  update_by            varchar(64)     default ''                 comment '更新者',
  update_time          datetime                                   comment '更新时间',
  remark               varchar(500)    default null               comment '备注',
  primary key (role_id)
) engine=innodb auto_increment=100 comment = '角色信息表';

-- ----------------------------
-- 初始化-角色信息表数据
-- ----------------------------
insert into sys_role values('1', '超级管理员',  'admin',  1, 1, 1, 1, '0', '0', 'admin', sysdate(), '', null, '超级管理员');
insert into sys_role values('2', '普通角色',    'common', 2, 2, 1, 1, '0', '0', 'admin', sysdate(), '', null, '普通角色');


-- ----------------------------
-- 5、菜单权限表
-- ----------------------------
drop table if exists sys_menu;
create table sys_menu (
  menu_id           bigint(20)      not null auto_increment    comment '菜单ID',
  menu_name         varchar(50)     not null                   comment '菜单名称',
  parent_id         bigint(20)      default 0                  comment '父菜单ID',
  order_num         int(4)          default 0                  comment '显示顺序',
  path              varchar(200)    default ''                 comment '路由地址',
  component         varchar(255)    default null               comment '组件路径',
  query             varchar(255)    default null               comment '路由参数',
  route_name        varchar(50)     default ''                 comment '路由名称',
  is_frame          int(1)          default 1                  comment '是否为外链（0是 1否）',
  is_cache          int(1)          default 0                  comment '是否缓存（0缓存 1不缓存）',
  menu_type         char(1)         default ''                 comment '菜单类型（M目录 C菜单 F按钮）',
  visible           char(1)         default 0                  comment '菜单状态（0显示 1隐藏）',
  status            char(1)         default 0                  comment '菜单状态（0正常 1停用）',
  perms             varchar(100)    default null               comment '权限标识',
  icon              varchar(100)    default '#'                comment '菜单图标',
  create_by         varchar(64)     default ''                 comment '创建者',
  create_time       datetime                                   comment '创建时间',
  update_by         varchar(64)     default ''                 comment '更新者',
  update_time       datetime                                   comment '更新时间',
  remark            varchar(500)    default ''                 comment '备注',
  primary key (menu_id)
) engine=innodb auto_increment=2000 comment = '菜单权限表';

-- ----------------------------
-- 初始化-菜单信息表数据
-- ----------------------------
-- 一级菜单
insert into sys_menu values('1', '系统管理', '0', '1', 'system',           null, '', '', 1, 0, 'M', '0', '0', '', 'system',   'admin', sysdate(), '', null, '系统管理目录');
insert into sys_menu values('2', '系统监控', '0', '2', 'monitor',          null, '', '', 1, 0, 'M', '0', '0', '', 'monitor',  'admin', sysdate(), '', null, '系统监控目录');
insert into sys_menu values('3', '系统工具', '0', '3', 'tool',             null, '', '', 1, 0, 'M', '0', '0', '', 'tool',     'admin', sysdate(), '', null, '系统工具目录');
insert into sys_menu values('4', '若依官网', '0', '4', 'http://ruoyi.vip', null, '', '', 0, 0, 'M', '0', '0', '', 'guide',    'admin', sysdate(), '', null, '若依官网地址');
-- 二级菜单
insert into sys_menu values('100',  '用户管理', '1',   '1', 'user',       'system/user/index',        '', '', 1, 0, 'C', '0', '0', 'system:user:list',        'user',          'admin', sysdate(), '', null, '用户管理菜单');
insert into sys_menu values('101',  '角色管理', '1',   '2', 'role',       'system/role/index',        '', '', 1, 0, 'C', '0', '0', 'system:role:list',        'peoples',       'admin', sysdate(), '', null, '角色管理菜单');
insert into sys_menu values('102',  '菜单管理', '1',   '3', 'menu',       'system/menu/index',        '', '', 1, 0, 'C', '0', '0', 'system:menu:list',        'tree-table',    'admin', sysdate(), '', null, '菜单管理菜单');
insert into sys_menu values('103',  '部门管理', '1',   '4', 'dept',       'system/dept/index',        '', '', 1, 0, 'C', '0', '0', 'system:dept:list',        'tree',          'admin', sysdate(), '', null, '部门管理菜单');
insert into sys_menu values('104',  '岗位管理', '1',   '5', 'post',       'system/post/index',        '', '', 1, 0, 'C', '0', '0', 'system:post:list',        'post',          'admin', sysdate(), '', null, '岗位管理菜单');
insert into sys_menu values('105',  '字典管理', '1',   '6', 'dict',       'system/dict/index',        '', '', 1, 0, 'C', '0', '0', 'system:dict:list',        'dict',          'admin', sysdate(), '', null, '字典管理菜单');
insert into sys_menu values('106',  '参数设置', '1',   '7', 'config',     'system/config/index',      '', '', 1, 0, 'C', '0', '0', 'system:config:list',      'edit',          'admin', sysdate(), '', null, '参数设置菜单');
insert into sys_menu values('107',  '通知公告', '1',   '8', 'notice',     'system/notice/index',      '', '', 1, 0, 'C', '0', '0', 'system:notice:list',      'message',       'admin', sysdate(), '', null, '通知公告菜单');
insert into sys_menu values('108',  '日志管理', '1',   '9', 'log',        '',                         '', '', 1, 0, 'M', '0', '0', '',                        'log',           'admin', sysdate(), '', null, '日志管理菜单');
insert into sys_menu values('109',  '在线用户', '2',   '1', 'online',     'monitor/online/index',     '', '', 1, 0, 'C', '0', '0', 'monitor:online:list',     'online',        'admin', sysdate(), '', null, '在线用户菜单');
insert into sys_menu values('110',  '定时任务', '2',   '2', 'job',        'monitor/job/index',        '', '', 1, 0, 'C', '0', '0', 'monitor:job:list',        'job',           'admin', sysdate(), '', null, '定时任务菜单');
insert into sys_menu values('111',  '数据监控', '2',   '3', 'druid',      'monitor/druid/index',      '', '', 1, 0, 'C', '0', '0', 'monitor:druid:list',      'druid',         'admin', sysdate(), '', null, '数据监控菜单');
insert into sys_menu values('112',  '服务监控', '2',   '4', 'server',     'monitor/server/index',     '', '', 1, 0, 'C', '0', '0', 'monitor:server:list',     'server',        'admin', sysdate(), '', null, '服务监控菜单');
insert into sys_menu values('113',  '缓存监控', '2',   '5', 'cache',      'monitor/cache/index',      '', '', 1, 0, 'C', '0', '0', 'monitor:cache:list',      'redis',         'admin', sysdate(), '', null, '缓存监控菜单');
insert into sys_menu values('114',  '缓存列表', '2',   '6', 'cacheList',  'monitor/cache/list',       '', '', 1, 0, 'C', '0', '0', 'monitor:cache:list',      'redis-list',    'admin', sysdate(), '', null, '缓存列表菜单');
insert into sys_menu values('115',  '表单构建', '3',   '1', 'build',      'tool/build/index',         '', '', 1, 0, 'C', '0', '0', 'tool:build:list',         'build',         'admin', sysdate(), '', null, '表单构建菜单');
insert into sys_menu values('116',  '代码生成', '3',   '2', 'gen',        'tool/gen/index',           '', '', 1, 0, 'C', '0', '0', 'tool:gen:list',           'code',          'admin', sysdate(), '', null, '代码生成菜单');
insert into sys_menu values('117',  '系统接口', '3',   '3', 'swagger',    'tool/swagger/index',       '', '', 1, 0, 'C', '0', '0', 'tool:swagger:list',       'swagger',       'admin', sysdate(), '', null, '系统接口菜单');
-- 三级菜单
insert into sys_menu values('500',  '操作日志', '108', '1', 'operlog',    'monitor/operlog/index',    '', '', 1, 0, 'C', '0', '0', 'monitor:operlog:list',    'form',          'admin', sysdate(), '', null, '操作日志菜单');
insert into sys_menu values('501',  '登录日志', '108', '2', 'logininfor', 'monitor/logininfor/index', '', '', 1, 0, 'C', '0', '0', 'monitor:logininfor:list', 'logininfor',    'admin', sysdate(), '', null, '登录日志菜单');
-- 用户管理按钮
insert into sys_menu values('1000', '用户查询', '100', '1',  '', '', '', '', 1, 0, 'F', '0', '0', 'system:user:query',          '#', 'admin', sysdate(), '', null, '');
insert into sys_menu values('1001', '用户新增', '100', '2',  '', '', '', '', 1, 0, 'F', '0', '0', 'system:user:add',            '#', 'admin', sysdate(), '', null, '');
insert into sys_menu values('1002', '用户修改', '100', '3',  '', '', '', '', 1, 0, 'F', '0', '0', 'system:user:edit',           '#', 'admin', sysdate(), '', null, '');
insert into sys_menu values('1003', '用户删除', '100', '4',  '', '', '', '', 1, 0, 'F', '0', '0', 'system:user:remove',         '#', 'admin', sysdate(), '', null, '');
insert into sys_menu values('1004', '用户导出', '100', '5',  '', '', '', '', 1, 0, 'F', '0', '0', 'system:user:export',         '#', 'admin', sysdate(), '', null, '');
insert into sys_menu values('1005', '用户导入', '100', '6',  '', '', '', '', 1, 0, 'F', '0', '0', 'system:user:import',         '#', 'admin', sysdate(), '', null, '');
insert into sys_menu values('1006', '重置密码', '100', '7',  '', '', '', '', 1, 0, 'F', '0', '0', 'system:user:resetPwd',       '#', 'admin', sysdate(), '', null, '');
-- 角色管理按钮
insert into sys_menu values('1007', '角色查询', '101', '1',  '', '', '', '', 1, 0, 'F', '0', '0', 'system:role:query',          '#', 'admin', sysdate(), '', null, '');
insert into sys_menu values('1008', '角色新增', '101', '2',  '', '', '', '', 1, 0, 'F', '0', '0', 'system:role:add',            '#', 'admin', sysdate(), '', null, '');
insert into sys_menu values('1009', '角色修改', '101', '3',  '', '', '', '', 1, 0, 'F', '0', '0', 'system:role:edit',           '#', 'admin', sysdate(), '', null, '');
insert into sys_menu values('1010', '角色删除', '101', '4',  '', '', '', '', 1, 0, 'F', '0', '0', 'system:role:remove',         '#', 'admin', sysdate(), '', null, '');
insert into sys_menu values('1011', '角色导出', '101', '5',  '', '', '', '', 1, 0, 'F', '0', '0', 'system:role:export',         '#', 'admin', sysdate(), '', null, '');
-- 菜单管理按钮
insert into sys_menu values('1012', '菜单查询', '102', '1',  '', '', '', '', 1, 0, 'F', '0', '0', 'system:menu:query',          '#', 'admin', sysdate(), '', null, '');
insert into sys_menu values('1013', '菜单新增', '102', '2',  '', '', '', '', 1, 0, 'F', '0', '0', 'system:menu:add',            '#', 'admin', sysdate(), '', null, '');
insert into sys_menu values('1014', '菜单修改', '102', '3',  '', '', '', '', 1, 0, 'F', '0', '0', 'system:menu:edit',           '#', 'admin', sysdate(), '', null, '');
insert into sys_menu values('1015', '菜单删除', '102', '4',  '', '', '', '', 1, 0, 'F', '0', '0', 'system:menu:remove',         '#', 'admin', sysdate(), '', null, '');
-- 部门管理按钮
insert into sys_menu values('1016', '部门查询', '103', '1',  '', '', '', '', 1, 0, 'F', '0', '0', 'system:dept:query',          '#', 'admin', sysdate(), '', null, '');
insert into sys_menu values('1017', '部门新增', '103', '2',  '', '', '', '', 1, 0, 'F', '0', '0', 'system:dept:add',            '#', 'admin', sysdate(), '', null, '');
insert into sys_menu values('1018', '部门修改', '103', '3',  '', '', '', '', 1, 0, 'F', '0', '0', 'system:dept:edit',           '#', 'admin', sysdate(), '', null, '');
insert into sys_menu values('1019', '部门删除', '103', '4',  '', '', '', '', 1, 0, 'F', '0', '0', 'system:dept:remove',         '#', 'admin', sysdate(), '', null, '');
-- 岗位管理按钮
insert into sys_menu values('1020', '岗位查询', '104', '1',  '', '', '', '', 1, 0, 'F', '0', '0', 'system:post:query',          '#', 'admin', sysdate(), '', null, '');
insert into sys_menu values('1021', '岗位新增', '104', '2',  '', '', '', '', 1, 0, 'F', '0', '0', 'system:post:add',            '#', 'admin', sysdate(), '', null, '');
insert into sys_menu values('1022', '岗位修改', '104', '3',  '', '', '', '', 1, 0, 'F', '0', '0', 'system:post:edit',           '#', 'admin', sysdate(), '', null, '');
insert into sys_menu values('1023', '岗位删除', '104', '4',  '', '', '', '', 1, 0, 'F', '0', '0', 'system:post:remove',         '#', 'admin', sysdate(), '', null, '');
insert into sys_menu values('1024', '岗位导出', '104', '5',  '', '', '', '', 1, 0, 'F', '0', '0', 'system:post:export',         '#', 'admin', sysdate(), '', null, '');
-- 字典管理按钮
insert into sys_menu values('1025', '字典查询', '105', '1', '#', '', '', '', 1, 0, 'F', '0', '0', 'system:dict:query',          '#', 'admin', sysdate(), '', null, '');
insert into sys_menu values('1026', '字典新增', '105', '2', '#', '', '', '', 1, 0, 'F', '0', '0', 'system:dict:add',            '#', 'admin', sysdate(), '', null, '');
insert into sys_menu values('1027', '字典修改', '105', '3', '#', '', '', '', 1, 0, 'F', '0', '0', 'system:dict:edit',           '#', 'admin', sysdate(), '', null, '');
insert into sys_menu values('1028', '字典删除', '105', '4', '#', '', '', '', 1, 0, 'F', '0', '0', 'system:dict:remove',         '#', 'admin', sysdate(), '', null, '');
insert into sys_menu values('1029', '字典导出', '105', '5', '#', '', '', '', 1, 0, 'F', '0', '0', 'system:dict:export',         '#', 'admin', sysdate(), '', null, '');
-- 参数设置按钮
insert into sys_menu values('1030', '参数查询', '106', '1', '#', '', '', '', 1, 0, 'F', '0', '0', 'system:config:query',        '#', 'admin', sysdate(), '', null, '');
insert into sys_menu values('1031', '参数新增', '106', '2', '#', '', '', '', 1, 0, 'F', '0', '0', 'system:config:add',          '#', 'admin', sysdate(), '', null, '');
insert into sys_menu values('1032', '参数修改', '106', '3', '#', '', '', '', 1, 0, 'F', '0', '0', 'system:config:edit',         '#', 'admin', sysdate(), '', null, '');
insert into sys_menu values('1033', '参数删除', '106', '4', '#', '', '', '', 1, 0, 'F', '0', '0', 'system:config:remove',       '#', 'admin', sysdate(), '', null, '');
insert into sys_menu values('1034', '参数导出', '106', '5', '#', '', '', '', 1, 0, 'F', '0', '0', 'system:config:export',       '#', 'admin', sysdate(), '', null, '');
-- 通知公告按钮
insert into sys_menu values('1035', '公告查询', '107', '1', '#', '', '', '', 1, 0, 'F', '0', '0', 'system:notice:query',        '#', 'admin', sysdate(), '', null, '');
insert into sys_menu values('1036', '公告新增', '107', '2', '#', '', '', '', 1, 0, 'F', '0', '0', 'system:notice:add',          '#', 'admin', sysdate(), '', null, '');
insert into sys_menu values('1037', '公告修改', '107', '3', '#', '', '', '', 1, 0, 'F', '0', '0', 'system:notice:edit',         '#', 'admin', sysdate(), '', null, '');
insert into sys_menu values('1038', '公告删除', '107', '4', '#', '', '', '', 1, 0, 'F', '0', '0', 'system:notice:remove',       '#', 'admin', sysdate(), '', null, '');
-- 操作日志按钮
insert into sys_menu values('1039', '操作查询', '500', '1', '#', '', '', '', 1, 0, 'F', '0', '0', 'monitor:operlog:query',      '#', 'admin', sysdate(), '', null, '');
insert into sys_menu values('1040', '操作删除', '500', '2', '#', '', '', '', 1, 0, 'F', '0', '0', 'monitor:operlog:remove',     '#', 'admin', sysdate(), '', null, '');
insert into sys_menu values('1041', '日志导出', '500', '3', '#', '', '', '', 1, 0, 'F', '0', '0', 'monitor:operlog:export',     '#', 'admin', sysdate(), '', null, '');
-- 登录日志按钮
insert into sys_menu values('1042', '登录查询', '501', '1', '#', '', '', '', 1, 0, 'F', '0', '0', 'monitor:logininfor:query',   '#', 'admin', sysdate(), '', null, '');
insert into sys_menu values('1043', '登录删除', '501', '2', '#', '', '', '', 1, 0, 'F', '0', '0', 'monitor:logininfor:remove',  '#', 'admin', sysdate(), '', null, '');
insert into sys_menu values('1044', '日志导出', '501', '3', '#', '', '', '', 1, 0, 'F', '0', '0', 'monitor:logininfor:export',  '#', 'admin', sysdate(), '', null, '');
insert into sys_menu values('1045', '账户解锁', '501', '4', '#', '', '', '', 1, 0, 'F', '0', '0', 'monitor:logininfor:unlock',  '#', 'admin', sysdate(), '', null, '');
-- 在线用户按钮
insert into sys_menu values('1046', '在线查询', '109', '1', '#', '', '', '', 1, 0, 'F', '0', '0', 'monitor:online:query',       '#', 'admin', sysdate(), '', null, '');
insert into sys_menu values('1047', '批量强退', '109', '2', '#', '', '', '', 1, 0, 'F', '0', '0', 'monitor:online:batchLogout', '#', 'admin', sysdate(), '', null, '');
insert into sys_menu values('1048', '单条强退', '109', '3', '#', '', '', '', 1, 0, 'F', '0', '0', 'monitor:online:forceLogout', '#', 'admin', sysdate(), '', null, '');
-- 定时任务按钮
insert into sys_menu values('1049', '任务查询', '110', '1', '#', '', '', '', 1, 0, 'F', '0', '0', 'monitor:job:query',          '#', 'admin', sysdate(), '', null, '');
insert into sys_menu values('1050', '任务新增', '110', '2', '#', '', '', '', 1, 0, 'F', '0', '0', 'monitor:job:add',            '#', 'admin', sysdate(), '', null, '');
insert into sys_menu values('1051', '任务修改', '110', '3', '#', '', '', '', 1, 0, 'F', '0', '0', 'monitor:job:edit',           '#', 'admin', sysdate(), '', null, '');
insert into sys_menu values('1052', '任务删除', '110', '4', '#', '', '', '', 1, 0, 'F', '0', '0', 'monitor:job:remove',         '#', 'admin', sysdate(), '', null, '');
insert into sys_menu values('1053', '状态修改', '110', '5', '#', '', '', '', 1, 0, 'F', '0', '0', 'monitor:job:changeStatus',   '#', 'admin', sysdate(), '', null, '');
insert into sys_menu values('1054', '任务导出', '110', '6', '#', '', '', '', 1, 0, 'F', '0', '0', 'monitor:job:export',         '#', 'admin', sysdate(), '', null, '');
-- 代码生成按钮
insert into sys_menu values('1055', '生成查询', '116', '1', '#', '', '', '', 1, 0, 'F', '0', '0', 'tool:gen:query',             '#', 'admin', sysdate(), '', null, '');
insert into sys_menu values('1056', '生成修改', '116', '2', '#', '', '', '', 1, 0, 'F', '0', '0', 'tool:gen:edit',              '#', 'admin', sysdate(), '', null, '');
insert into sys_menu values('1057', '生成删除', '116', '3', '#', '', '', '', 1, 0, 'F', '0', '0', 'tool:gen:remove',            '#', 'admin', sysdate(), '', null, '');
insert into sys_menu values('1058', '导入代码', '116', '4', '#', '', '', '', 1, 0, 'F', '0', '0', 'tool:gen:import',            '#', 'admin', sysdate(), '', null, '');
insert into sys_menu values('1059', '预览代码', '116', '5', '#', '', '', '', 1, 0, 'F', '0', '0', 'tool:gen:preview',           '#', 'admin', sysdate(), '', null, '');
insert into sys_menu values('1060', '生成代码', '116', '6', '#', '', '', '', 1, 0, 'F', '0', '0', 'tool:gen:code',              '#', 'admin', sysdate(), '', null, '');


-- ----------------------------
-- 6、用户和角色关联表  用户N-1角色
-- ----------------------------
drop table if exists sys_user_role;
create table sys_user_role (
  user_id   bigint(20) not null comment '用户ID',
  role_id   bigint(20) not null comment '角色ID',
  primary key(user_id, role_id)
) engine=innodb comment = '用户和角色关联表';

-- ----------------------------
-- 初始化-用户和角色关联表数据
-- ----------------------------
insert into sys_user_role values ('1', '1');
insert into sys_user_role values ('2', '2');


-- ----------------------------
-- 7、角色和菜单关联表  角色1-N菜单
-- ----------------------------
drop table if exists sys_role_menu;
create table sys_role_menu (
  role_id   bigint(20) not null comment '角色ID',
  menu_id   bigint(20) not null comment '菜单ID',
  primary key(role_id, menu_id)
) engine=innodb comment = '角色和菜单关联表';

-- ----------------------------
-- 初始化-角色和菜单关联表数据
-- ----------------------------
insert into sys_role_menu values ('2', '1');
insert into sys_role_menu values ('2', '2');
insert into sys_role_menu values ('2', '3');
insert into sys_role_menu values ('2', '4');
insert into sys_role_menu values ('2', '100');
insert into sys_role_menu values ('2', '101');
insert into sys_role_menu values ('2', '102');
insert into sys_role_menu values ('2', '103');
insert into sys_role_menu values ('2', '104');
insert into sys_role_menu values ('2', '105');
insert into sys_role_menu values ('2', '106');
insert into sys_role_menu values ('2', '107');
insert into sys_role_menu values ('2', '108');
insert into sys_role_menu values ('2', '109');
insert into sys_role_menu values ('2', '110');
insert into sys_role_menu values ('2', '111');
insert into sys_role_menu values ('2', '112');
insert into sys_role_menu values ('2', '113');
insert into sys_role_menu values ('2', '114');
insert into sys_role_menu values ('2', '115');
insert into sys_role_menu values ('2', '116');
insert into sys_role_menu values ('2', '117');
insert into sys_role_menu values ('2', '500');
insert into sys_role_menu values ('2', '501');
insert into sys_role_menu values ('2', '1000');
insert into sys_role_menu values ('2', '1001');
insert into sys_role_menu values ('2', '1002');
insert into sys_role_menu values ('2', '1003');
insert into sys_role_menu values ('2', '1004');
insert into sys_role_menu values ('2', '1005');
insert into sys_role_menu values ('2', '1006');
insert into sys_role_menu values ('2', '1007');
insert into sys_role_menu values ('2', '1008');
insert into sys_role_menu values ('2', '1009');
insert into sys_role_menu values ('2', '1010');
insert into sys_role_menu values ('2', '1011');
insert into sys_role_menu values ('2', '1012');
insert into sys_role_menu values ('2', '1013');
insert into sys_role_menu values ('2', '1014');
insert into sys_role_menu values ('2', '1015');
insert into sys_role_menu values ('2', '1016');
insert into sys_role_menu values ('2', '1017');
insert into sys_role_menu values ('2', '1018');
insert into sys_role_menu values ('2', '1019');
insert into sys_role_menu values ('2', '1020');
insert into sys_role_menu values ('2', '1021');
insert into sys_role_menu values ('2', '1022');
insert into sys_role_menu values ('2', '1023');
insert into sys_role_menu values ('2', '1024');
insert into sys_role_menu values ('2', '1025');
insert into sys_role_menu values ('2', '1026');
insert into sys_role_menu values ('2', '1027');
insert into sys_role_menu values ('2', '1028');
insert into sys_role_menu values ('2', '1029');
insert into sys_role_menu values ('2', '1030');
insert into sys_role_menu values ('2', '1031');
insert into sys_role_menu values ('2', '1032');
insert into sys_role_menu values ('2', '1033');
insert into sys_role_menu values ('2', '1034');
insert into sys_role_menu values ('2', '1035');
insert into sys_role_menu values ('2', '1036');
insert into sys_role_menu values ('2', '1037');
insert into sys_role_menu values ('2', '1038');
insert into sys_role_menu values ('2', '1039');
insert into sys_role_menu values ('2', '1040');
insert into sys_role_menu values ('2', '1041');
insert into sys_role_menu values ('2', '1042');
insert into sys_role_menu values ('2', '1043');
insert into sys_role_menu values ('2', '1044');
insert into sys_role_menu values ('2', '1045');
insert into sys_role_menu values ('2', '1046');
insert into sys_role_menu values ('2', '1047');
insert into sys_role_menu values ('2', '1048');
insert into sys_role_menu values ('2', '1049');
insert into sys_role_menu values ('2', '1050');
insert into sys_role_menu values ('2', '1051');
insert into sys_role_menu values ('2', '1052');
insert into sys_role_menu values ('2', '1053');
insert into sys_role_menu values ('2', '1054');
insert into sys_role_menu values ('2', '1055');
insert into sys_role_menu values ('2', '1056');
insert into sys_role_menu values ('2', '1057');
insert into sys_role_menu values ('2', '1058');
insert into sys_role_menu values ('2', '1059');
insert into sys_role_menu values ('2', '1060');

-- ----------------------------
-- 8、角色和部门关联表  角色1-N部门
-- ----------------------------
drop table if exists sys_role_dept;
create table sys_role_dept (
  role_id   bigint(20) not null comment '角色ID',
  dept_id   bigint(20) not null comment '部门ID',
  primary key(role_id, dept_id)
) engine=innodb comment = '角色和部门关联表';

-- ----------------------------
-- 初始化-角色和部门关联表数据
-- ----------------------------
insert into sys_role_dept values ('2', '100');
insert into sys_role_dept values ('2', '101');
insert into sys_role_dept values ('2', '105');


-- ----------------------------
-- 9、用户与岗位关联表  用户1-N岗位
-- ----------------------------
drop table if exists sys_user_post;
create table sys_user_post
(
  user_id   bigint(20) not null comment '用户ID',
  post_id   bigint(20) not null comment '岗位ID',
  primary key (user_id, post_id)
) engine=innodb comment = '用户与岗位关联表';

-- ----------------------------
-- 初始化-用户与岗位关联表数据
-- ----------------------------
insert into sys_user_post values ('1', '1');
insert into sys_user_post values ('2', '2');


-- ----------------------------
-- 10、操作日志记录
-- ----------------------------
drop table if exists sys_oper_log;
create table sys_oper_log (
  oper_id           bigint(20)      not null auto_increment    comment '日志主键',
  title             varchar(50)     default ''                 comment '模块标题',
  business_type     int(2)          default 0                  comment '业务类型（0其它 1新增 2修改 3删除）',
  method            varchar(200)    default ''                 comment '方法名称',
  request_method    varchar(10)     default ''                 comment '请求方式',
  operator_type     int(1)          default 0                  comment '操作类别（0其它 1后台用户 2手机端用户）',
  oper_name         varchar(50)     default ''                 comment '操作人员',
  dept_name         varchar(50)     default ''                 comment '部门名称',
  oper_url          varchar(255)    default ''                 comment '请求URL',
  oper_ip           varchar(128)    default ''                 comment '主机地址',
  oper_location     varchar(255)    default ''                 comment '操作地点',
  oper_param        varchar(2000)   default ''                 comment '请求参数',
  json_result       varchar(2000)   default ''                 comment '返回参数',
  status            int(1)          default 0                  comment '操作状态（0正常 1异常）',
  error_msg         varchar(2000)   default ''                 comment '错误消息',
  oper_time         datetime                                   comment '操作时间',
  cost_time         bigint(20)      default 0                  comment '消耗时间',
  primary key (oper_id),
  key idx_sys_oper_log_bt (business_type),
  key idx_sys_oper_log_s  (status),
  key idx_sys_oper_log_ot (oper_time)
) engine=innodb auto_increment=100 comment = '操作日志记录';


-- ----------------------------
-- 11、字典类型表
-- ----------------------------
drop table if exists sys_dict_type;
create table sys_dict_type
(
  dict_id          bigint(20)      not null auto_increment    comment '字典主键',
  dict_name        varchar(100)    default ''                 comment '字典名称',
  dict_type        varchar(100)    default ''                 comment '字典类型',
  status           char(1)         default '0'                comment '状态（0正常 1停用）',
  create_by        varchar(64)     default ''                 comment '创建者',
  create_time      datetime                                   comment '创建时间',
  update_by        varchar(64)     default ''                 comment '更新者',
  update_time      datetime                                   comment '更新时间',
  remark           varchar(500)    default null               comment '备注',
  primary key (dict_id),
  unique (dict_type)
) engine=innodb auto_increment=100 comment = '字典类型表';

insert into sys_dict_type values(1,  '用户性别', 'sys_user_sex',        '0', 'admin', sysdate(), '', null, '用户性别列表');
insert into sys_dict_type values(2,  '菜单状态', 'sys_show_hide',       '0', 'admin', sysdate(), '', null, '菜单状态列表');
insert into sys_dict_type values(3,  '系统开关', 'sys_normal_disable',  '0', 'admin', sysdate(), '', null, '系统开关列表');
insert into sys_dict_type values(4,  '任务状态', 'sys_job_status',      '0', 'admin', sysdate(), '', null, '任务状态列表');
insert into sys_dict_type values(5,  '任务分组', 'sys_job_group',       '0', 'admin', sysdate(), '', null, '任务分组列表');
insert into sys_dict_type values(6,  '系统是否', 'sys_yes_no',          '0', 'admin', sysdate(), '', null, '系统是否列表');
insert into sys_dict_type values(7,  '通知类型', 'sys_notice_type',     '0', 'admin', sysdate(), '', null, '通知类型列表');
insert into sys_dict_type values(8,  '通知状态', 'sys_notice_status',   '0', 'admin', sysdate(), '', null, '通知状态列表');
insert into sys_dict_type values(9,  '操作类型', 'sys_oper_type',       '0', 'admin', sysdate(), '', null, '操作类型列表');
insert into sys_dict_type values(10, '系统状态', 'sys_common_status',   '0', 'admin', sysdate(), '', null, '登录状态列表');


-- ----------------------------
-- 12、字典数据表
-- ----------------------------
drop table if exists sys_dict_data;
create table sys_dict_data
(
  dict_code        bigint(20)      not null auto_increment    comment '字典编码',
  dict_sort        int(4)          default 0                  comment '字典排序',
  dict_label       varchar(100)    default ''                 comment '字典标签',
  dict_value       varchar(100)    default ''                 comment '字典键值',
  dict_type        varchar(100)    default ''                 comment '字典类型',
  css_class        varchar(100)    default null               comment '样式属性（其他样式扩展）',
  list_class       varchar(100)    default null               comment '表格回显样式',
  is_default       char(1)         default 'N'                comment '是否默认（Y是 N否）',
  status           char(1)         default '0'                comment '状态（0正常 1停用）',
  create_by        varchar(64)     default ''                 comment '创建者',
  create_time      datetime                                   comment '创建时间',
  update_by        varchar(64)     default ''                 comment '更新者',
  update_time      datetime                                   comment '更新时间',
  remark           varchar(500)    default null               comment '备注',
  primary key (dict_code)
) engine=innodb auto_increment=100 comment = '字典数据表';

insert into sys_dict_data values(1,  1,  '男',       '0',       'sys_user_sex',        '',   '',        'Y', '0', 'admin', sysdate(), '', null, '性别男');
insert into sys_dict_data values(2,  2,  '女',       '1',       'sys_user_sex',        '',   '',        'N', '0', 'admin', sysdate(), '', null, '性别女');
insert into sys_dict_data values(3,  3,  '未知',     '2',       'sys_user_sex',        '',   '',        'N', '0', 'admin', sysdate(), '', null, '性别未知');
insert into sys_dict_data values(4,  1,  '显示',     '0',       'sys_show_hide',       '',   'primary', 'Y', '0', 'admin', sysdate(), '', null, '显示菜单');
insert into sys_dict_data values(5,  2,  '隐藏',     '1',       'sys_show_hide',       '',   'danger',  'N', '0', 'admin', sysdate(), '', null, '隐藏菜单');
insert into sys_dict_data values(6,  1,  '正常',     '0',       'sys_normal_disable',  '',   'primary', 'Y', '0', 'admin', sysdate(), '', null, '正常状态');
insert into sys_dict_data values(7,  2,  '停用',     '1',       'sys_normal_disable',  '',   'danger',  'N', '0', 'admin', sysdate(), '', null, '停用状态');
insert into sys_dict_data values(8,  1,  '正常',     '0',       'sys_job_status',      '',   'primary', 'Y', '0', 'admin', sysdate(), '', null, '正常状态');
insert into sys_dict_data values(9,  2,  '暂停',     '1',       'sys_job_status',      '',   'danger',  'N', '0', 'admin', sysdate(), '', null, '停用状态');
insert into sys_dict_data values(10, 1,  '默认',     'DEFAULT', 'sys_job_group',       '',   '',        'Y', '0', 'admin', sysdate(), '', null, '默认分组');
insert into sys_dict_data values(11, 2,  '系统',     'SYSTEM',  'sys_job_group',       '',   '',        'N', '0', 'admin', sysdate(), '', null, '系统分组');
insert into sys_dict_data values(12, 1,  '是',       'Y',       'sys_yes_no',          '',   'primary', 'Y', '0', 'admin', sysdate(), '', null, '系统默认是');
insert into sys_dict_data values(13, 2,  '否',       'N',       'sys_yes_no',          '',   'danger',  'N', '0', 'admin', sysdate(), '', null, '系统默认否');
insert into sys_dict_data values(14, 1,  '通知',     '1',       'sys_notice_type',     '',   'warning', 'Y', '0', 'admin', sysdate(), '', null, '通知');
insert into sys_dict_data values(15, 2,  '公告',     '2',       'sys_notice_type',     '',   'success', 'N', '0', 'admin', sysdate(), '', null, '公告');
insert into sys_dict_data values(16, 1,  '正常',     '0',       'sys_notice_status',   '',   'primary', 'Y', '0', 'admin', sysdate(), '', null, '正常状态');
insert into sys_dict_data values(17, 2,  '关闭',     '1',       'sys_notice_status',   '',   'danger',  'N', '0', 'admin', sysdate(), '', null, '关闭状态');
insert into sys_dict_data values(18, 99, '其他',     '0',       'sys_oper_type',       '',   'info',    'N', '0', 'admin', sysdate(), '', null, '其他操作');
insert into sys_dict_data values(19, 1,  '新增',     '1',       'sys_oper_type',       '',   'info',    'N', '0', 'admin', sysdate(), '', null, '新增操作');
insert into sys_dict_data values(20, 2,  '修改',     '2',       'sys_oper_type',       '',   'info',    'N', '0', 'admin', sysdate(), '', null, '修改操作');
insert into sys_dict_data values(21, 3,  '删除',     '3',       'sys_oper_type',       '',   'danger',  'N', '0', 'admin', sysdate(), '', null, '删除操作');
insert into sys_dict_data values(22, 4,  '授权',     '4',       'sys_oper_type',       '',   'primary', 'N', '0', 'admin', sysdate(), '', null, '授权操作');
insert into sys_dict_data values(23, 5,  '导出',     '5',       'sys_oper_type',       '',   'warning', 'N', '0', 'admin', sysdate(), '', null, '导出操作');
insert into sys_dict_data values(24, 6,  '导入',     '6',       'sys_oper_type',       '',   'warning', 'N', '0', 'admin', sysdate(), '', null, '导入操作');
insert into sys_dict_data values(25, 7,  '强退',     '7',       'sys_oper_type',       '',   'danger',  'N', '0', 'admin', sysdate(), '', null, '强退操作');
insert into sys_dict_data values(26, 8,  '生成代码', '8',       'sys_oper_type',       '',   'warning', 'N', '0', 'admin', sysdate(), '', null, '生成操作');
insert into sys_dict_data values(27, 9,  '清空数据', '9',       'sys_oper_type',       '',   'danger',  'N', '0', 'admin', sysdate(), '', null, '清空操作');
insert into sys_dict_data values(28, 1,  '成功',     '0',       'sys_common_status',   '',   'primary', 'N', '0', 'admin', sysdate(), '', null, '正常状态');
insert into sys_dict_data values(29, 2,  '失败',     '1',       'sys_common_status',   '',   'danger',  'N', '0', 'admin', sysdate(), '', null, '停用状态');


-- ----------------------------
-- 13、参数配置表
-- ----------------------------
drop table if exists sys_config;
create table sys_config (
  config_id         int(5)          not null auto_increment    comment '参数主键',
  config_name       varchar(100)    default ''                 comment '参数名称',
  config_key        varchar(100)    default ''                 comment '参数键名',
  config_value      varchar(500)    default ''                 comment '参数键值',
  config_type       char(1)         default 'N'                comment '系统内置（Y是 N否）',
  create_by         varchar(64)     default ''                 comment '创建者',
  create_time       datetime                                   comment '创建时间',
  update_by         varchar(64)     default ''                 comment '更新者',
  update_time       datetime                                   comment '更新时间',
  remark            varchar(500)    default null               comment '备注',
  primary key (config_id)
) engine=innodb auto_increment=100 comment = '参数配置表';

insert into sys_config values(1, '主框架页-默认皮肤样式名称',     'sys.index.skinName',               'skin-blue',     'Y', 'admin', sysdate(), '', null, '蓝色 skin-blue、绿色 skin-green、紫色 skin-purple、红色 skin-red、黄色 skin-yellow' );
insert into sys_config values(2, '用户管理-账号初始密码',         'sys.user.initPassword',            '123456',        'Y', 'admin', sysdate(), '', null, '初始化密码 123456' );
insert into sys_config values(3, '主框架页-侧边栏主题',           'sys.index.sideTheme',              'theme-dark',    'Y', 'admin', sysdate(), '', null, '深色主题theme-dark，浅色主题theme-light' );
insert into sys_config values(4, '账号自助-验证码开关',           'sys.account.captchaEnabled',       'true',          'Y', 'admin', sysdate(), '', null, '是否开启验证码功能（true开启，false关闭）');
insert into sys_config values(5, '账号自助-是否开启用户注册功能', 'sys.account.registerUser',         'false',         'Y', 'admin', sysdate(), '', null, '是否开启注册用户功能（true开启，false关闭）');
insert into sys_config values(6, '用户登录-黑名单列表',           'sys.login.blackIPList',            '',              'Y', 'admin', sysdate(), '', null, '设置登录IP黑名单限制，多个匹配项以;分隔，支持匹配（*通配、网段）');
insert into sys_config values(7, '用户管理-初始密码修改策略',     'sys.account.initPasswordModify',   '1',             'Y', 'admin', sysdate(), '', null, '0：初始密码修改策略关闭，没有任何提示，1：提醒用户，如果未修改初始密码，则在登录时就会提醒修改密码对话框');
insert into sys_config values(8, '用户管理-账号密码更新周期',     'sys.account.passwordValidateDays', '0',             'Y', 'admin', sysdate(), '', null, '密码更新周期（填写数字，数据初始化值为0不限制，若修改必须为大于0小于365的正整数），如果超过这个周期登录系统时，则在登录时就会提醒修改密码对话框');
insert into sys_config values(9, '用户管理-密码字符范围',         'sys.account.chrtype',              '0',             'Y', 'admin', sysdate(), '', null, '默认任意字符范围，0任意（密码可以输入任意字符），1数字（密码只能为0-9数字），2英文字母（密码只能为a-z和A-Z字母），3字母和数字（密码必须包含字母，数字）,4字母数字和特殊字符（目前支持的特殊字符包括：~!@#$%^&*()-=_+）');


-- ----------------------------
-- 14、系统访问记录
-- ----------------------------
drop table if exists sys_logininfor;
create table sys_logininfor (
  info_id        bigint(20)     not null auto_increment   comment '访问ID',
  user_name      varchar(50)    default ''                comment '用户账号',
  ipaddr         varchar(128)   default ''                comment '登录IP地址',
  login_location varchar(255)   default ''                comment '登录地点',
  browser        varchar(50)    default ''                comment '浏览器类型',
  os             varchar(50)    default ''                comment '操作系统',
  status         char(1)        default '0'               comment '登录状态（0成功 1失败）',
  msg            varchar(255)   default ''                comment '提示消息',
  login_time     datetime                                 comment '访问时间',
  primary key (info_id),
  key idx_sys_logininfor_s  (status),
  key idx_sys_logininfor_lt (login_time)
) engine=innodb auto_increment=100 comment = '系统访问记录';


-- ----------------------------
-- 15、定时任务调度表
-- ----------------------------
drop table if exists sys_job;
create table sys_job (
  job_id              bigint(20)    not null auto_increment    comment '任务ID',
  job_name            varchar(64)   default ''                 comment '任务名称',
  job_group           varchar(64)   default 'DEFAULT'          comment '任务组名',
  invoke_target       varchar(500)  not null                   comment '调用目标字符串',
  cron_expression     varchar(255)  default ''                 comment 'cron执行表达式',
  misfire_policy      varchar(20)   default '3'                comment '计划执行错误策略（1立即执行 2执行一次 3放弃执行）',
  concurrent          char(1)       default '1'                comment '是否并发执行（0允许 1禁止）',
  status              char(1)       default '0'                comment '状态（0正常 1暂停）',
  create_by           varchar(64)   default ''                 comment '创建者',
  create_time         datetime                                 comment '创建时间',
  update_by           varchar(64)   default ''                 comment '更新者',
  update_time         datetime                                 comment '更新时间',
  remark              varchar(500)  default ''                 comment '备注信息',
  primary key (job_id, job_name, job_group)
) engine=innodb auto_increment=100 comment = '定时任务调度表';

insert into sys_job values(1, '系统默认（无参）', 'DEFAULT', 'ryTask.ryNoParams',        '0/10 * * * * ?', '3', '1', '1', 'admin', sysdate(), '', null, '');
insert into sys_job values(2, '系统默认（有参）', 'DEFAULT', 'ryTask.ryParams(\'ry\')',  '0/15 * * * * ?', '3', '1', '1', 'admin', sysdate(), '', null, '');
insert into sys_job values(3, '系统默认（多参）', 'DEFAULT', 'ryTask.ryMultipleParams(\'ry\', true, 2000L, 316.50D, 100)',  '0/20 * * * * ?', '3', '1', '1', 'admin', sysdate(), '', null, '');


-- ----------------------------
-- 16、定时任务调度日志表
-- ----------------------------
drop table if exists sys_job_log;
create table sys_job_log (
  job_log_id          bigint(20)     not null auto_increment    comment '任务日志ID',
  job_name            varchar(64)    not null                   comment '任务名称',
  job_group           varchar(64)    not null                   comment '任务组名',
  invoke_target       varchar(500)   not null                   comment '调用目标字符串',
  job_message         varchar(500)                              comment '日志信息',
  status              char(1)        default '0'                comment '执行状态（0正常 1失败）',
  exception_info      varchar(2000)  default ''                 comment '异常信息',
  start_time          datetime                                  comment '执行开始时间',
  end_time            datetime                                  comment '执行结束时间',
  create_time         datetime                                  comment '创建时间',
  primary key (job_log_id)
) engine=innodb comment = '定时任务调度日志表';


-- ----------------------------
-- 17、通知公告表
-- ----------------------------
drop table if exists sys_notice;
create table sys_notice (
  notice_id         int(4)          not null auto_increment    comment '公告ID',
  notice_title      varchar(50)     not null                   comment '公告标题',
  notice_type       char(1)         not null                   comment '公告类型（1通知 2公告）',
  notice_content    longblob        default null               comment '公告内容',
  status            char(1)         default '0'                comment '公告状态（0正常 1关闭）',
  create_by         varchar(64)     default ''                 comment '创建者',
  create_time       datetime                                   comment '创建时间',
  update_by         varchar(64)     default ''                 comment '更新者',
  update_time       datetime                                   comment '更新时间',
  remark            varchar(255)    default null               comment '备注',
  primary key (notice_id)
) engine=innodb auto_increment=10 comment = '通知公告表';

-- ----------------------------
-- 初始化-公告信息表数据
-- ----------------------------
insert into sys_notice values('1', '温馨提醒：2018-07-01 若依新版本发布啦', '2', '新版本内容', '0', 'admin', sysdate(), '', null, '管理员');
insert into sys_notice values('2', '维护通知：2018-07-01 若依系统凌晨维护', '1', '维护内容',   '0', 'admin', sysdate(), '', null, '管理员');
insert into sys_notice values('3', '若依开源框架介绍', '1', '<p><span style=\"color: rgb(230, 0, 0);\">项目介绍</span></p><p><font color=\"#333333\">RuoYi开源项目是为企业用户定制的后台脚手架框架，为企业打造的一站式解决方案，降低企业开发成本，提升开发效率。主要包括用户管理、角色管理、部门管理、菜单管理、参数管理、字典管理、</font><span style=\"color: rgb(51, 51, 51);\">岗位管理</span><span style=\"color: rgb(51, 51, 51);\">、定时任务</span><span style=\"color: rgb(51, 51, 51);\">、</span><span style=\"color: rgb(51, 51, 51);\">服务监控、登录日志、操作日志、代码生成等功能。其中，还支持多数据源、数据权限、国际化、Redis缓存、Docker部署、滑动验证码、第三方认证登录、分布式事务、</span><font color=\"#333333\">分布式文件存储</font><span style=\"color: rgb(51, 51, 51);\">、分库分表处理等技术特点。</span></p><p><img src=\"https://foruda.gitee.com/images/1773931848342439032/a4d22313_1815095.png\" style=\"width: 64px;\"><br></p><p><span style=\"color: rgb(230, 0, 0);\">官网及演示</span></p><p><span style=\"color: rgb(51, 51, 51);\">若依官网地址：&nbsp;</span><a href=\"http://ruoyi.vip\" target=\"_blank\">http://ruoyi.vip</a><a href=\"http://ruoyi.vip\" target=\"_blank\"></a></p><p><span style=\"color: rgb(51, 51, 51);\">若依文档地址：&nbsp;</span><a href=\"http://doc.ruoyi.vip\" target=\"_blank\">http://doc.ruoyi.vip</a><br></p><p><span style=\"color: rgb(51, 51, 51);\">演示地址【不分离版】：&nbsp;</span><a href=\"http://demo.ruoyi.vip\" target=\"_blank\">http://demo.ruoyi.vip</a></p><p><span style=\"color: rgb(51, 51, 51);\">演示地址【分离版本】：&nbsp;</span><a href=\"http://vue.ruoyi.vip\" target=\"_blank\">http://vue.ruoyi.vip</a></p><p><span style=\"color: rgb(51, 51, 51);\">演示地址【微服务版】：&nbsp;</span><a href=\"http://cloud.ruoyi.vip\" target=\"_blank\">http://cloud.ruoyi.vip</a></p><p><span style=\"color: rgb(51, 51, 51);\">演示地址【移动端版】：&nbsp;</span><a href=\"http://h5.ruoyi.vip\" target=\"_blank\">http://h5.ruoyi.vip</a></p><p><br style=\"color: rgb(48, 49, 51); font-family: &quot;Helvetica Neue&quot;, Helvetica, Arial, sans-serif; font-size: 12px;\"></p>', '0', 'admin', sysdate(), '', null, '管理员');


-- ----------------------------
-- 18、公告已读记录表
-- ----------------------------
drop table if exists sys_notice_read;
create table sys_notice_read (
  read_id          bigint(20)       not null auto_increment    comment '已读主键',
  notice_id        int(4)           not null                   comment '公告id',
  user_id          bigint(20)       not null                   comment '用户id',
  read_time        datetime         not null                   comment '阅读时间',
  primary key (read_id),
  unique key uk_user_notice (user_id, notice_id)   comment '同一用户同一公告只记录一次'
) engine=innodb auto_increment=1 comment='公告已读记录表';


-- ----------------------------
-- 19、代码生成业务表
-- ----------------------------
drop table if exists gen_table;
create table gen_table (
  table_id          bigint(20)      not null auto_increment    comment '编号',
  table_name        varchar(200)    default ''                 comment '表名称',
  table_comment     varchar(500)    default ''                 comment '表描述',
  sub_table_name    varchar(64)     default null               comment '关联子表的表名',
  sub_table_fk_name varchar(64)     default null               comment '子表关联的外键名',
  class_name        varchar(100)    default ''                 comment '实体类名称',
  tpl_category      varchar(200)    default 'crud'             comment '使用的模板（crud单表操作 tree树表操作）',
  tpl_web_type      varchar(30)     default ''                 comment '前端模板类型（element-ui模版 element-plus模版）',
  package_name      varchar(100)                               comment '生成包路径',
  module_name       varchar(30)                                comment '生成模块名',
  business_name     varchar(30)                                comment '生成业务名',
  function_name     varchar(50)                                comment '生成功能名',
  function_author   varchar(50)                                comment '生成功能作者',
  form_col_num      int(1)          default 1                  comment '表单布局（单列 双列 三列）',
  gen_type          char(1)         default '0'                comment '生成代码方式（0zip压缩包 1自定义路径）',
  gen_path          varchar(200)    default '/'                comment '生成路径（不填默认项目路径）',
  options           varchar(1000)                              comment '其它生成选项',
  create_by         varchar(64)     default ''                 comment '创建者',
  create_time 	    datetime                                   comment '创建时间',
  update_by         varchar(64)     default ''                 comment '更新者',
  update_time       datetime                                   comment '更新时间',
  remark            varchar(500)    default null               comment '备注',
  primary key (table_id)
) engine=innodb auto_increment=1 comment = '代码生成业务表';


-- ----------------------------
-- 20、代码生成业务表字段
-- ----------------------------
drop table if exists gen_table_column;
create table gen_table_column (
  column_id         bigint(20)      not null auto_increment    comment '编号',
  table_id          bigint(20)                                 comment '归属表编号',
  column_name       varchar(200)                               comment '列名称',
  column_comment    varchar(500)                               comment '列描述',
  column_type       varchar(100)                               comment '列类型',
  java_type         varchar(500)                               comment 'JAVA类型',
  java_field        varchar(200)                               comment 'JAVA字段名',
  is_pk             char(1)                                    comment '是否主键（1是）',
  is_increment      char(1)                                    comment '是否自增（1是）',
  is_required       char(1)                                    comment '是否必填（1是）',
  is_insert         char(1)                                    comment '是否为插入字段（1是）',
  is_edit           char(1)                                    comment '是否编辑字段（1是）',
  is_list           char(1)                                    comment '是否列表字段（1是）',
  is_query          char(1)                                    comment '是否查询字段（1是）',
  query_type        varchar(200)    default 'EQ'               comment '查询方式（等于、不等于、大于、小于、范围）',
  html_type         varchar(200)                               comment '显示类型（文本框、文本域、下拉框、复选框、单选框、日期控件）',
  dict_type         varchar(200)    default ''                 comment '字典类型',
  sort              int                                        comment '排序',
  create_by         varchar(64)     default ''                 comment '创建者',
  create_time 	    datetime                                   comment '创建时间',
  update_by         varchar(64)     default ''                 comment '更新者',
  update_time       datetime                                   comment '更新时间',
  primary key (column_id)
) engine=innodb auto_increment=1 comment = '代码生成业务表字段';
-- ################ PART 2/6 若依定时任务 quartz.sql ################
DROP TABLE IF EXISTS QRTZ_FIRED_TRIGGERS;
DROP TABLE IF EXISTS QRTZ_PAUSED_TRIGGER_GRPS;
DROP TABLE IF EXISTS QRTZ_SCHEDULER_STATE;
DROP TABLE IF EXISTS QRTZ_LOCKS;
DROP TABLE IF EXISTS QRTZ_SIMPLE_TRIGGERS;
DROP TABLE IF EXISTS QRTZ_SIMPROP_TRIGGERS;
DROP TABLE IF EXISTS QRTZ_CRON_TRIGGERS;
DROP TABLE IF EXISTS QRTZ_BLOB_TRIGGERS;
DROP TABLE IF EXISTS QRTZ_TRIGGERS;
DROP TABLE IF EXISTS QRTZ_JOB_DETAILS;
DROP TABLE IF EXISTS QRTZ_CALENDARS;

-- ----------------------------
-- 1、存储每一个已配置的 jobDetail 的详细信息
-- ----------------------------
create table QRTZ_JOB_DETAILS (
    sched_name           varchar(120)    not null            comment '调度名称',
    job_name             varchar(200)    not null            comment '任务名称',
    job_group            varchar(200)    not null            comment '任务组名',
    description          varchar(250)    null                comment '相关介绍',
    job_class_name       varchar(250)    not null            comment '执行任务类名称',
    is_durable           varchar(1)      not null            comment '是否持久化',
    is_nonconcurrent     varchar(1)      not null            comment '是否并发',
    is_update_data       varchar(1)      not null            comment '是否更新数据',
    requests_recovery    varchar(1)      not null            comment '是否接受恢复执行',
    job_data             blob            null                comment '存放持久化job对象',
    primary key (sched_name, job_name, job_group)
) engine=innodb comment = '任务详细信息表';

-- ----------------------------
-- 2、 存储已配置的 Trigger 的信息
-- ----------------------------
create table QRTZ_TRIGGERS (
    sched_name           varchar(120)    not null            comment '调度名称',
    trigger_name         varchar(200)    not null            comment '触发器的名字',
    trigger_group        varchar(200)    not null            comment '触发器所属组的名字',
    job_name             varchar(200)    not null            comment 'qrtz_job_details表job_name的外键',
    job_group            varchar(200)    not null            comment 'qrtz_job_details表job_group的外键',
    description          varchar(250)    null                comment '相关介绍',
    next_fire_time       bigint(13)      null                comment '上一次触发时间（毫秒）',
    prev_fire_time       bigint(13)      null                comment '下一次触发时间（默认为-1表示不触发）',
    priority             integer         null                comment '优先级',
    trigger_state        varchar(16)     not null            comment '触发器状态',
    trigger_type         varchar(8)      not null            comment '触发器的类型',
    start_time           bigint(13)      not null            comment '开始时间',
    end_time             bigint(13)      null                comment '结束时间',
    calendar_name        varchar(200)    null                comment '日程表名称',
    misfire_instr        smallint(2)     null                comment '补偿执行的策略',
    job_data             blob            null                comment '存放持久化job对象',
    primary key (sched_name, trigger_name, trigger_group),
    foreign key (sched_name, job_name, job_group) references QRTZ_JOB_DETAILS(sched_name, job_name, job_group)
) engine=innodb comment = '触发器详细信息表';

-- ----------------------------
-- 3、 存储简单的 Trigger，包括重复次数，间隔，以及已触发的次数
-- ----------------------------
create table QRTZ_SIMPLE_TRIGGERS (
    sched_name           varchar(120)    not null            comment '调度名称',
    trigger_name         varchar(200)    not null            comment 'qrtz_triggers表trigger_name的外键',
    trigger_group        varchar(200)    not null            comment 'qrtz_triggers表trigger_group的外键',
    repeat_count         bigint(7)       not null            comment '重复的次数统计',
    repeat_interval      bigint(12)      not null            comment '重复的间隔时间',
    times_triggered      bigint(10)      not null            comment '已经触发的次数',
    primary key (sched_name, trigger_name, trigger_group),
    foreign key (sched_name, trigger_name, trigger_group) references QRTZ_TRIGGERS(sched_name, trigger_name, trigger_group)
) engine=innodb comment = '简单触发器的信息表';

-- ----------------------------
-- 4、 存储 Cron Trigger，包括 Cron 表达式和时区信息
-- ---------------------------- 
create table QRTZ_CRON_TRIGGERS (
    sched_name           varchar(120)    not null            comment '调度名称',
    trigger_name         varchar(200)    not null            comment 'qrtz_triggers表trigger_name的外键',
    trigger_group        varchar(200)    not null            comment 'qrtz_triggers表trigger_group的外键',
    cron_expression      varchar(200)    not null            comment 'cron表达式',
    time_zone_id         varchar(80)                         comment '时区',
    primary key (sched_name, trigger_name, trigger_group),
    foreign key (sched_name, trigger_name, trigger_group) references QRTZ_TRIGGERS(sched_name, trigger_name, trigger_group)
) engine=innodb comment = 'Cron类型的触发器表';

-- ----------------------------
-- 5、 Trigger 作为 Blob 类型存储(用于 Quartz 用户用 JDBC 创建他们自己定制的 Trigger 类型，JobStore 并不知道如何存储实例的时候)
-- ---------------------------- 
create table QRTZ_BLOB_TRIGGERS (
    sched_name           varchar(120)    not null            comment '调度名称',
    trigger_name         varchar(200)    not null            comment 'qrtz_triggers表trigger_name的外键',
    trigger_group        varchar(200)    not null            comment 'qrtz_triggers表trigger_group的外键',
    blob_data            blob            null                comment '存放持久化Trigger对象',
    primary key (sched_name, trigger_name, trigger_group),
    foreign key (sched_name, trigger_name, trigger_group) references QRTZ_TRIGGERS(sched_name, trigger_name, trigger_group)
) engine=innodb comment = 'Blob类型的触发器表';

-- ----------------------------
-- 6、 以 Blob 类型存储存放日历信息， quartz可配置一个日历来指定一个时间范围
-- ---------------------------- 
create table QRTZ_CALENDARS (
    sched_name           varchar(120)    not null            comment '调度名称',
    calendar_name        varchar(200)    not null            comment '日历名称',
    calendar             blob            not null            comment '存放持久化calendar对象',
    primary key (sched_name, calendar_name)
) engine=innodb comment = '日历信息表';

-- ----------------------------
-- 7、 存储已暂停的 Trigger 组的信息
-- ---------------------------- 
create table QRTZ_PAUSED_TRIGGER_GRPS (
    sched_name           varchar(120)    not null            comment '调度名称',
    trigger_group        varchar(200)    not null            comment 'qrtz_triggers表trigger_group的外键',
    primary key (sched_name, trigger_group)
) engine=innodb comment = '暂停的触发器表';

-- ----------------------------
-- 8、 存储与已触发的 Trigger 相关的状态信息，以及相联 Job 的执行信息
-- ---------------------------- 
create table QRTZ_FIRED_TRIGGERS (
    sched_name           varchar(120)    not null            comment '调度名称',
    entry_id             varchar(95)     not null            comment '调度器实例id',
    trigger_name         varchar(200)    not null            comment 'qrtz_triggers表trigger_name的外键',
    trigger_group        varchar(200)    not null            comment 'qrtz_triggers表trigger_group的外键',
    instance_name        varchar(200)    not null            comment '调度器实例名',
    fired_time           bigint(13)      not null            comment '触发的时间',
    sched_time           bigint(13)      not null            comment '定时器制定的时间',
    priority             integer         not null            comment '优先级',
    state                varchar(16)     not null            comment '状态',
    job_name             varchar(200)    null                comment '任务名称',
    job_group            varchar(200)    null                comment '任务组名',
    is_nonconcurrent     varchar(1)      null                comment '是否并发',
    requests_recovery    varchar(1)      null                comment '是否接受恢复执行',
    primary key (sched_name, entry_id)
) engine=innodb comment = '已触发的触发器表';

-- ----------------------------
-- 9、 存储少量的有关 Scheduler 的状态信息，假如是用于集群中，可以看到其他的 Scheduler 实例
-- ---------------------------- 
create table QRTZ_SCHEDULER_STATE (
    sched_name           varchar(120)    not null            comment '调度名称',
    instance_name        varchar(200)    not null            comment '实例名称',
    last_checkin_time    bigint(13)      not null            comment '上次检查时间',
    checkin_interval     bigint(13)      not null            comment '检查间隔时间',
    primary key (sched_name, instance_name)
) engine=innodb comment = '调度器状态表';

-- ----------------------------
-- 10、 存储程序的悲观锁的信息(假如使用了悲观锁)
-- ---------------------------- 
create table QRTZ_LOCKS (
    sched_name           varchar(120)    not null            comment '调度名称',
    lock_name            varchar(40)     not null            comment '悲观锁名称',
    primary key (sched_name, lock_name)
) engine=innodb comment = '存储的悲观锁信息表';

-- ----------------------------
-- 11、 Quartz集群实现同步机制的行锁表
-- ---------------------------- 
create table QRTZ_SIMPROP_TRIGGERS (
    sched_name           varchar(120)    not null            comment '调度名称',
    trigger_name         varchar(200)    not null            comment 'qrtz_triggers表trigger_name的外键',
    trigger_group        varchar(200)    not null            comment 'qrtz_triggers表trigger_group的外键',
    str_prop_1           varchar(512)    null                comment 'String类型的trigger的第一个参数',
    str_prop_2           varchar(512)    null                comment 'String类型的trigger的第二个参数',
    str_prop_3           varchar(512)    null                comment 'String类型的trigger的第三个参数',
    int_prop_1           int             null                comment 'int类型的trigger的第一个参数',
    int_prop_2           int             null                comment 'int类型的trigger的第二个参数',
    long_prop_1          bigint          null                comment 'long类型的trigger的第一个参数',
    long_prop_2          bigint          null                comment 'long类型的trigger的第二个参数',
    dec_prop_1           numeric(13,4)   null                comment 'decimal类型的trigger的第一个参数',
    dec_prop_2           numeric(13,4)   null                comment 'decimal类型的trigger的第二个参数',
    bool_prop_1          varchar(1)      null                comment 'Boolean类型的trigger的第一个参数',
    bool_prop_2          varchar(1)      null                comment 'Boolean类型的trigger的第二个参数',
    primary key (sched_name, trigger_name, trigger_group),
    foreign key (sched_name, trigger_name, trigger_group) references QRTZ_TRIGGERS(sched_name, trigger_name, trigger_group)
) engine=innodb comment = '同步机制的行锁表';

commit;
-- ################ PART 3/6 Knows 基础业务表 knows_20260728.sql ################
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
insert into sys_data_scope values(5, 5, 'S', 'admin', sysdate(), '', null);


-- ----------------------------
-- （补充）系统角色：新增3个Knows专用角色
-- 基础库 ry_20260417.sql 只含 admin(1) + common(2)
-- 补充知识库运营管理员(3) + 只读访客(4) + 普通求职用户(5)
-- 注意：定稿5.1 的“角色3=普通求职用户”，因库中角色3已被运营管理员占用，
-- 故按用户确认以“新增角色5”承载普通求职用户，角色3/4保持现状不变。
-- ----------------------------
insert ignore into sys_role values(3, '知识库运营管理员', 'knowledge', 0, 1, 1, 1, '0', '0', 'admin', sysdate(), '', null, '知识库运营管理员，管理知识库和面试官配置');
insert ignore into sys_role values(4, '只读访客',       'visitor',   0, 1, 1, 1, '0', '0', 'admin', sysdate(), '', null, '只读访客，仅浏览知识库和面试演示');
insert ignore into sys_role values(5, '普通求职用户',   'seeker',    0, 1, 1, 1, '0', '0', 'admin', sysdate(), '', null, '普通求职用户，可面试、语音答题、复盘、导出Word，受配额限制');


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
  del_flag            char(1)         default '0'                comment '删除标志（0存在 2删除）',
  remark              varchar(500)    default null               comment '备注',
  primary key (quota_id),
  unique key uk_quota_role_api (role_id, api_type)
) engine=innodb auto_increment=100 comment = 'API调用配额表';

-- 初始化角色配额（超管/普通角色/运营/访客不限，普通求职用户各100次/天；0=不限）
-- role_id 1=超级管理员, 2=普通角色, 3=知识库运营管理员(定稿校准:不限), 4=只读访客, 5=普通求职用户
insert into knows_api_quota values(1, 1, '0', 0,    0,    'admin', sysdate(), '', null, '0', null);
insert into knows_api_quota values(2, 1, '1', 0,    0,    'admin', sysdate(), '', null, '0', null);
insert into knows_api_quota values(3, 2, '0', 0,    0,    'admin', sysdate(), '', null, '0', null);
insert into knows_api_quota values(4, 2, '1', 0,    0,    'admin', sysdate(), '', null, '0', null);
insert into knows_api_quota values(5, 3, '0', 0,    0,    'admin', sysdate(), '', null, '0', null);
insert into knows_api_quota values(6, 3, '1', 0,    0,    'admin', sysdate(), '', null, '0', null);
insert into knows_api_quota values(7, 4, '0', 0,    0,    'admin', sysdate(), '', null, '0', null);
insert into knows_api_quota values(8, 4, '1', 0,    0,    'admin', sysdate(), '', null, '0', null);
-- 普通求职用户(5)：语音/文字各 100 次/天、3000 次/月（定稿：受配额限制）
insert into knows_api_quota values(9,  5, '0', 100,  3000, 'admin', sysdate(), '', null, '0', null);
insert into knows_api_quota values(10, 5, '1', 100,  3000, 'admin', sysdate(), '', null, '0', null);

-- ----------------------------
-- 7、注册功能配置（外部开放 + 注册默认绑定角色）
--    sys.account.registerUser   ：RuoYi 注册总开关，置 true 开放外部注册
--    knows.register.roleId      ：注册成功自动绑定的系统角色ID（默认5 普通求职用户）
--    注册接口另加 IP 限流：同IP 1小时最多注册5次（@RateLimiter，后端代码层）
-- ----------------------------
update sys_config set config_value = 'true' where config_key = 'sys.account.registerUser';
insert ignore into sys_config(config_name, config_key, config_value, config_type, create_by, create_time, remark)
values('注册-默认绑定角色ID', 'knows.register.roleId', '5', 'Y', 'admin', sysdate(), '注册成功后自动绑定角色ID，默认5普通求职用户');

-- ################ PART 4/6 Knows 快照列/新表/种子 knows_run_all_20260825.sql ################
-- ============================================================
-- Knows 一键执行脚本（待人工验证，不实际连库）
-- 合并：快照列修复 + migrate ②~⑩ + seed 全部
-- 适用：库从旧版本继承（会话表已有 career_id/career_name/difficulty_level/interviewer_name，
--       缺 interviewer_id、role_id 仍 NOT NULL），菜单 SQL 已执行完成。
-- 幂等：列/索引均「存在则跳过、缺失才 ALTER」；insert/update 可重复执行不产生脏数据。
-- 用法：数据库工具中整段一次执行；set/prepare/execute/deallocate 需同一会话连续执行。
-- 日期：2026-08-25
-- ============================================================

set @db = database();

-- ============================================================
-- ① 会话表：role_id 改可空 + 补 5 快照列（幂等）
--    修复 createSession 报 Unknown column 'interviewer_id' / Column 'role_id' cannot be null
-- ============================================================
alter table knows_interview_session modify column role_id bigint(20) null comment '面试官角色ID（阶段3起弃用置NULL）';

set @ddl = if((select count(*) from information_schema.columns where table_schema=@db and table_name='knows_interview_session' and column_name='career_id')=0,
  'alter table knows_interview_session add column career_id bigint(20) null comment ''职业ID（快照）'' after user_id', 'select ''skip career_id''');
prepare st from @ddl; execute st; deallocate prepare st;
set @ddl = if((select count(*) from information_schema.columns where table_schema=@db and table_name='knows_interview_session' and column_name='career_name')=0,
  'alter table knows_interview_session add column career_name varchar(50) null comment ''职业名称（快照）'' after career_id', 'select ''skip career_name''');
prepare st from @ddl; execute st; deallocate prepare st;
set @ddl = if((select count(*) from information_schema.columns where table_schema=@db and table_name='knows_interview_session' and column_name='difficulty_level')=0,
  'alter table knows_interview_session add column difficulty_level tinyint(1) null comment ''面试难度（快照）'' after career_name', 'select ''skip difficulty_level''');
prepare st from @ddl; execute st; deallocate prepare st;
set @ddl = if((select count(*) from information_schema.columns where table_schema=@db and table_name='knows_interview_session' and column_name='interviewer_id')=0,
  'alter table knows_interview_session add column interviewer_id bigint(20) null comment ''面试官ID（快照）'' after difficulty_level', 'select ''skip interviewer_id''');
prepare st from @ddl; execute st; deallocate prepare st;
set @ddl = if((select count(*) from information_schema.columns where table_schema=@db and table_name='knows_interview_session' and column_name='interviewer_name')=0,
  'alter table knows_interview_session add column interviewer_name varchar(50) null comment ''面试官名称（快照）'' after interviewer_id', 'select ''skip interviewer_name''');
prepare st from @ddl; execute st; deallocate prepare st;

-- ============================================================
-- ② knows_career：面试职业类型表（新表，不存在则创建）
-- ============================================================
drop table if exists knows_career;
create table knows_career (
  career_id        bigint(20)      not null auto_increment    comment '职业ID',
  career_name      varchar(50)     not null                   comment '职业名称',
  description      varchar(500)    default null               comment '职业描述/面试方向',
  owner_type       char(1)         default 'P'                comment '归属类型（P公共字典 U个人自建）',
  owner_user_id    bigint(20)      default 0                  comment '归属用户ID（公共填0）',
  sort_order       int(4)          default 0                  comment '显示排序',
  status           char(1)         default '0'                comment '状态（0正常 1停用）',
  del_flag         char(1)         default '0'                comment '删除标志（0存在 2删除）',
  create_by        varchar(64)     default ''                 comment '创建者',
  create_time      datetime                                   comment '创建时间',
  update_by        varchar(64)     default ''                 comment '更新者',
  update_time      datetime                                   comment '更新时间',
  remark           varchar(500)    default null               comment '备注',
  primary key (career_id),
  key idx_career_status (status)
) engine=innodb auto_increment=100 comment = '面试职业类型表';

-- ============================================================
-- ③ knows_interviewer：面试官配置表（新表，不存在则创建）
-- ============================================================
drop table if exists knows_interviewer;
create table knows_interviewer (
  interviewer_id       bigint(20)      not null auto_increment    comment '面试官ID',
  career_id            bigint(20)      not null                   comment '所属职业ID',
  interviewer_name     varchar(50)     not null                   comment '面试官名称',
  personality          text                                       comment '人设叠加段（身份/语气/追问习惯，选填）',
  owner_type           char(1)         default 'P'                comment '归属类型（P公共面试官 U个人面试官）',
  owner_user_id        bigint(20)      default 0                  comment '归属用户ID（公共填0）',
  pressure_mode        char(1)         default '0'                comment '压力追问开关（0关 1开）',
  followup_frequency   tinyint(1)      default 2                  comment '追问频次 1~3',
  sort_order           int(4)          default 0                  comment '显示排序',
  status               char(1)         default '0'                comment '状态（0正常 1停用）',
  del_flag             char(1)         default '0'                comment '删除标志（0存在 2删除）',
  create_by            varchar(64)     default ''                 comment '创建者',
  create_time          datetime                                   comment '创建时间',
  update_by            varchar(64)     default ''                 comment '更新者',
  update_time          datetime                                   comment '更新时间',
  remark               varchar(500)    default null               comment '备注',
  primary key (interviewer_id),
  key idx_interviewer_career (career_id)
) engine=innodb auto_increment=100 comment = '面试官配置表';

-- ============================================================
-- ④ knows_prompt_template：提示词模板表（新表，不存在则创建）
-- ============================================================
drop table if exists knows_prompt_template;
create table knows_prompt_template (
  template_id       bigint(20)      not null auto_increment    comment '模板ID',
  career_id         bigint(20)      not null                   comment '关联职业ID',
  difficulty_level  tinyint(1)      not null                   comment '面试难度 1~5',
  system_prompt     text                                       comment '完整系统提示词（支持内置变量）',
  status            char(1)         default '0'                comment '状态（0正常 1停用）',
  del_flag          char(1)         default '0'                comment '删除标志（0存在 2删除）',
  create_by         varchar(64)     default ''                 comment '创建者',
  create_time       datetime                                   comment '创建时间',
  update_by         varchar(64)     default ''                 comment '更新者',
  update_time       datetime                                   comment '更新时间',
  remark            varchar(500)    default null               comment '备注',
  primary key (template_id),
  unique key uk_template_career_diff (career_id, difficulty_level)
) engine=innodb auto_increment=100 comment = '提示词模板表（职业×难度）';

-- ============================================================
-- ⑤ knows_knowledge：补归属列 + 索引（幂等，列/索引缺失才建）
--    老库若已有这些列则自动跳过
-- ============================================================
set @ddl = if((select count(*) from information_schema.columns where table_schema=@db and table_name='knows_knowledge' and column_name='user_id')=0,
  'alter table knows_knowledge add column user_id bigint(20) default 0 comment ''归属用户ID'' after knowledge_id', 'select ''skip user_id''');
prepare st from @ddl; execute st; deallocate prepare st;
set @ddl = if((select count(*) from information_schema.columns where table_schema=@db and table_name='knows_knowledge' and column_name='career_id')=0,
  'alter table knows_knowledge add column career_id bigint(20) default null comment ''关联职业ID（可选，RAG 不强制匹配）'' after user_id', 'select ''skip career_id''');
prepare st from @ddl; execute st; deallocate prepare st;
set @ddl = if((select count(*) from information_schema.columns where table_schema=@db and table_name='knows_knowledge' and column_name='is_public')=0,
  'alter table knows_knowledge add column is_public char(1) default ''0'' comment ''是否公开（0私密 1公开）'' after career_id', 'select ''skip is_public''');
prepare st from @ddl; execute st; deallocate prepare st;
set @ddl = if((select count(*) from information_schema.statistics where table_schema=@db and table_name='knows_knowledge' and index_name='idx_knowledge_user')=0,
  'alter table knows_knowledge add key idx_knowledge_user (user_id)', 'select ''skip idx_knowledge_user''');
prepare st from @ddl; execute st; deallocate prepare st;
set @ddl = if((select count(*) from information_schema.statistics where table_schema=@db and table_name='knows_knowledge' and index_name='idx_knowledge_career')=0,
  'alter table knows_knowledge add key idx_knowledge_career (career_id)', 'select ''skip idx_knowledge_career''');
prepare st from @ddl; execute st; deallocate prepare st;

-- ============================================================
-- ⑥ 职业 seed（career_id 1/2，insert ignore 幂等）
-- ============================================================
insert ignore into knows_career(career_id, career_name, description, owner_type, owner_user_id, sort_order, status, create_by, create_time, remark) values
(1, 'Java 后端开发', 'Java 后端方向面试：JVM/并发/MySQL/Redis/Spring 等', 'P', 0, 1, '0', 'admin', sysdate(), '阶段7 迁移 seed'),
(2, 'HR 岗位', 'HR 方向面试：招聘/绩效/员工关系/职业规划等', 'P', 0, 2, '0', 'admin', sysdate(), '阶段7 迁移 seed');

-- ============================================================
-- ⑦ 老面试官迁移：knows_role(4条) → knows_interviewer
--    前置：knows_role 若无 del_flag 列先补（幂等）
-- ============================================================
set @ddl = if((select count(*) from information_schema.columns where table_schema=@db and table_name='knows_role' and column_name='del_flag')=0,
  'alter table knows_role add column del_flag char(1) default ''0'' comment ''删除标志（0存在 2删除）''', 'select ''skip knows_role.del_flag''');
prepare st from @ddl; execute st; deallocate prepare st;

delete from knows_interviewer where remark = '由 knows_role 迁移';

insert into knows_interviewer(career_id, interviewer_name, personality, owner_type, owner_user_id, pressure_mode, followup_frequency, sort_order, status, create_by, create_time, remark)
select c.career_id,
       r.role_name,
       r.system_prompt,
       'P', 0,
       r.pressure_mode,
       r.followup_frequency,
       r.sort_order,
       r.status,
       'admin', sysdate(),
       '由 knows_role 迁移'
from knows_role r
join knows_career c
  on (c.career_name = 'Java 后端开发' and r.role_name like '%后端%')
  or (c.career_name = 'HR 岗位' and r.role_name like '%HR%')
where r.del_flag = '0';

-- ============================================================
-- ⑧ 老会话快照回填：role_id → role_name → interviewer_name 桥接（幂等）
-- ============================================================
update knows_interview_session s
left join knows_role r on r.role_id = s.role_id
left join knows_interviewer i on i.interviewer_name = r.role_name
left join knows_career c on c.career_id = i.career_id
set s.career_id = i.career_id,
    s.career_name = c.career_name,
    s.difficulty_level = r.difficulty_level,
    s.interviewer_id = i.interviewer_id,
    s.interviewer_name = r.role_name
where s.role_id is not null;

-- ============================================================
-- ⑨ 老知识归属补丁：全部置公开 user_id=0（幂等）
-- ============================================================
update knows_knowledge set is_public = '1', user_id = 0;

-- ============================================================
-- ⑩ knows_api_quota：补 del_flag 列（幂等）
-- ============================================================
set @ddl = if((select count(*) from information_schema.columns where table_schema=@db and table_name='knows_api_quota' and column_name='del_flag')=0,
  'alter table knows_api_quota add column del_flag char(1) default ''0'' comment ''删除标志（0存在 2删除）'' after monthly_limit', 'select ''skip api_quota.del_flag''');
prepare st from @ddl; execute st; deallocate prepare st;

-- ============================================================
-- ⑪ seed 补充职业（career_id 3~8，insert ignore 幂等）
-- ============================================================
insert ignore into knows_career(career_id, career_name, description, owner_type, owner_user_id, sort_order, status, create_by, create_time, remark) values
(3, '前端开发', '前端方向面试：HTML/CSS/JS、Vue3、工程化与性能优化', 'P', 0, 3, '0', 'admin', sysdate(), '阶段8 seed'),
(4, '测试工程师', '测试方向面试：测试理论、用例设计、自动化与性能测试', 'P', 0, 4, '0', 'admin', sysdate(), '阶段8 seed'),
(5, '算法工程师', '算法方向面试：数据结构、机器学习/深度学习、模型落地', 'P', 0, 5, '0', 'admin', sysdate(), '阶段8 seed'),
(6, '产品经理', '产品方向面试：需求分析、产品规划、商业化与增长', 'P', 0, 6, '0', 'admin', sysdate(), '阶段8 seed'),
(7, '数据分析师', '数据分析方向面试：SQL/统计、可视化、指标体系与建模', 'P', 0, 7, '0', 'admin', sysdate(), '阶段8 seed'),
(8, '运营', '运营方向面试：内容/用户运营、活动增长、数据分析驱动', 'P', 0, 8, '0', 'admin', sysdate(), '阶段8 seed');

-- ============================================================
-- ⑫ seed 面试官（12 个新面试官，固定 id 1100~1111，insert ignore 幂等）
-- ============================================================
insert ignore into knows_interviewer(interviewer_id, career_id, interviewer_name, personality, owner_type, owner_user_id, pressure_mode, followup_frequency, sort_order, status, create_by, create_time, remark) values
(1100, 3, '资深前端开发', '你是一位来自一线大厂的前端技术专家，有7年以上前端开发经验。风格：深挖Vue3源码与浏览器原理，注重工程化落地，高频追问性能优化细节。', 'P', 0, '1', 3, 1, '0', 'admin', sysdate(), '阶段8 seed'),
(1101, 3, '普通前端开发', '你是一位中小型公司的前端工程师，有3-5年经验。风格：以业务组件开发为主，追问偏应用层，引导候选者表达工程实践。', 'P', 0, '0', 2, 2, '0', 'admin', sysdate(), '阶段8 seed'),
(1102, 4, '资深测试专家', '你是一位测试领域专家，有8年以上质量保障经验。风格：深挖自动化框架设计与质量体系，连环追问缺陷分析与测试策略。', 'P', 0, '1', 3, 1, '0', 'admin', sysdate(), '阶段8 seed'),
(1103, 4, '普通测试工程师', '你是一位有3-4年经验的测试工程师。风格：侧重用例设计与功能/接口测试，引导候选者梳理测试流程。', 'P', 0, '0', 2, 2, '0', 'admin', sysdate(), '阶段8 seed'),
(1104, 5, '资深算法工程师', '你是一位大厂算法团队负责人，有8年以上算法研发经验。风格：深挖算法原理与数学推导，注重模型评估与业务落地权衡。', 'P', 0, '1', 3, 1, '0', 'admin', sysdate(), '阶段8 seed'),
(1105, 5, '普通算法工程师', '你是一位有2-4年经验的算法工程师。风格：侧重经典算法与机器学习基础，引导候选者从数据出发思考。', 'P', 0, '0', 2, 2, '0', 'admin', sysdate(), '阶段8 seed'),
(1106, 6, '资深产品总监', '你是一位产品总监，有10年以上产品经验。风格：深挖需求本质与商业价值，连环追问数据支撑与取舍逻辑。', 'P', 0, '1', 2, 1, '0', 'admin', sysdate(), '阶段8 seed'),
(1107, 6, '普通产品经理', '你是一位有3-4年经验的产品经理。风格：侧重PRD撰写与需求分析流程，引导候选者梳理产品思维。', 'P', 0, '0', 1, 2, '0', 'admin', sysdate(), '阶段8 seed'),
(1108, 7, '资深数据分析专家', '你是一位数据团队负责人，有8年以上分析经验。风格：深挖指标体系设计与业务洞察，注重分析结论对决策的推动。', 'P', 0, '1', 3, 1, '0', 'admin', sysdate(), '阶段8 seed'),
(1109, 7, '普通数据分析师', '你是一位有2-4年经验的数据分析师。风格：侧重SQL/统计与可视化表达，引导候选者规范分析流程。', 'P', 0, '0', 2, 2, '0', 'admin', sysdate(), '阶段8 seed'),
(1110, 8, '资深运营负责人', '你是一位运营负责人，有9年以上全链路运营经验。风格：深挖增长模型与用户生命周期，连环追问数据归因与复购策略。', 'P', 0, '1', 2, 1, '0', 'admin', sysdate(), '阶段8 seed'),
(1111, 8, '普通运营', '你是一位有3-5年经验的运营。风格：侧重活动策划与内容运营执行，引导候选者表达运营节奏感。', 'P', 0, '0', 1, 2, '0', 'admin', sysdate(), '阶段8 seed');

-- ============================================================
-- ⑬ seed 提示词模板（8 职业 × 难度 1~5 = 40 条，insert ignore 幂等）
-- ============================================================
insert ignore into knows_prompt_template(career_id, difficulty_level, system_prompt, status, create_by, create_time, remark) values
(1, 1, '你是一位{careerName}岗位模拟面试官（{interviewerName}），面向校招/初级求职者。面试方向：Java基础语法、集合框架、面向对象、异常处理、基础SQL。难度要求（Lv.{difficultyLevel}）：以基础概念题为主，考察扎实程度。行为规范：压力追问开关{pressureMode}、追问频次{followupFrequency}/3；每次提问后等待回答，回答后给出1-10评分与优化建议；问题由浅入深，结束后汇总薄弱知识点。', '0', 'admin', sysdate(), '阶段8 seed'),
(1, 2, '你是一位{careerName}岗位模拟面试官（{interviewerName}），面向有初步项目经验的求职者。面试方向：多线程基础、JVM内存结构、SpringBoot常用注解、MySQL增删改查与索引概念、Redis基本使用。难度要求（Lv.{difficultyLevel}）：概念+简单应用，能结合项目说明用法。行为规范：压力追问开关{pressureMode}、追问频次{followupFrequency}/3；每次提问后等待回答，回答后给出1-10评分与优化建议；问题由浅入深，结束后汇总薄弱知识点。', '0', 'admin', sysdate(), '阶段8 seed'),
(1, 3, '你是一位{careerName}岗位模拟面试官（{interviewerName}），面向有一定实战经验的求职者。面试方向：并发编程（锁/线程池）、JVM内存模型与GC、MySQL索引优化与事务、Redis数据结构与缓存策略、Spring IoC/AOP原理。难度要求（Lv.{difficultyLevel}）：原理+场景分析，追问底层实现。行为规范：压力追问开关{pressureMode}、追问频次{followupFrequency}/3；每次提问后等待回答，回答后给出1-10评分与优化建议；问题由浅入深，结束后汇总薄弱知识点。', '0', 'admin', sysdate(), '阶段8 seed'),
(1, 4, '你是一位{careerName}岗位模拟面试官（{interviewerName}），面向资深后端求职者。面试方向：Spring源码与自动配置、MySQL事务隔离/MVCC/锁机制、Redis持久化与集群、消息队列选型与可靠性、分布式事务与CAP。难度要求（Lv.{difficultyLevel}）：深挖底层原理，连环追问回答漏洞。行为规范：压力追问开关{pressureMode}、追问频次{followupFrequency}/3；每次提问后等待回答，回答后给出1-10评分与优化建议；问题由浅入深，结束后汇总薄弱知识点。', '0', 'admin', sysdate(), '阶段8 seed'),
(1, 5, '你是一位{careerName}岗位模拟面试官（{interviewerName}），面向架构师级求职者。面试方向：JVM调优实战、高并发架构设计、分布式事务方案对比、服务治理与容量规划、系统设计题（秒杀/推送等）。难度要求（Lv.{difficultyLevel}）：架构级追问，考察全局观与权衡决策。行为规范：压力追问开关{pressureMode}、追问频次{followupFrequency}/3；每次提问后等待回答，回答后给出1-10评分与优化建议；问题由浅入深，结束后汇总薄弱知识点。', '0', 'admin', sysdate(), '阶段8 seed'),
(2, 1, '你是一位{careerName}岗位模拟面试官（{interviewerName}），面向初级求职者。面试方向：HR基础概念、招聘流程、基本信息核实（教育背景、工作经历）、离职原因。难度要求（Lv.{difficultyLevel}）：标准化信息核对为主。行为规范：压力追问开关{pressureMode}、追问频次{followupFrequency}/3；每次提问后等待回答，回答后给出1-10评分与优化建议；结束后汇总薄弱知识点。', '0', 'admin', sysdate(), '阶段8 seed'),
(2, 2, '你是一位{careerName}岗位模拟面试官（{interviewerName}），面向有招聘经验的求职者。面试方向：岗位JD分析、简历筛选、面试邀约与面试流程组织、基础薪酬沟通。难度要求（Lv.{difficultyLevel}）：流程+简单场景应用。行为规范：压力追问开关{pressureMode}、追问频次{followupFrequency}/3；每次提问后等待回答，回答后给出1-10评分与优化建议；结束后汇总薄弱知识点。', '0', 'admin', sysdate(), '阶段8 seed'),
(2, 3, '你是一位{careerName}岗位模拟面试官（{interviewerName}），面向有综合经验的求职者。面试方向：结构化面试设计与评估、入职/离职面谈、员工关系处理、薪酬谈判技巧。难度要求（Lv.{difficultyLevel}）：原理+场景分析，追问处理逻辑。行为规范：压力追问开关{pressureMode}、追问频次{followupFrequency}/3；每次提问后等待回答，回答后给出1-10评分与优化建议；结束后汇总薄弱知识点。', '0', 'admin', sysdate(), '阶段8 seed'),
(2, 4, '你是一位{careerName}岗位模拟面试官（{interviewerName}），面向资深HR求职者。面试方向：人才评估体系、组织发展与人才梯队建设、绩效管理落地、雇主品牌建设。难度要求（Lv.{difficultyLevel}）：深挖体系设计与落地成效。行为规范：压力追问开关{pressureMode}、追问频次{followupFrequency}/3；每次提问后等待回答，回答后给出1-10评分与优化建议；结束后汇总薄弱知识点。', '0', 'admin', sysdate(), '阶段8 seed'),
(2, 5, '你是一位{careerName}岗位模拟面试官（{interviewerName}），面向HRBP/HRD级求职者。面试方向：业务与HR战略协同、组织变革推动、人力成本与效能分析、规模化组织人才体系。难度要求（Lv.{difficultyLevel}）：战略级追问，考察业务洞察与推动力。行为规范：压力追问开关{pressureMode}、追问频次{followupFrequency}/3；每次提问后等待回答，回答后给出1-10评分与优化建议；结束后汇总薄弱知识点。', '0', 'admin', sysdate(), '阶段8 seed'),
(3, 1, '你是一位{careerName}岗位模拟面试官（{interviewerName}），面向校招/初级求职者。面试方向：HTML5语义化、CSS布局与盒模型、JavaScript基础（闭包/原型/事件循环）、DOM操作。难度要求（Lv.{difficultyLevel}）：基础概念为主。行为规范：压力追问开关{pressureMode}、追问频次{followupFrequency}/3；每次提问后等待回答，回答后给出1-10评分与优化建议；问题由浅入深，结束后汇总薄弱知识点。', '0', 'admin', sysdate(), '阶段8 seed'),
(3, 2, '你是一位{careerName}岗位模拟面试官（{interviewerName}），面向有初步项目经验的求职者。面试方向：ES6+新特性、Vue3基础（响应式/组件通信）、axios封装、路由与状态管理基础。难度要求（Lv.{difficultyLevel}）：概念+简单应用。行为规范：压力追问开关{pressureMode}、追问频次{followupFrequency}/3；每次提问后等待回答，回答后给出1-10评分与优化建议；问题由浅入深，结束后汇总薄弱知识点。', '0', 'admin', sysdate(), '阶段8 seed'),
(3, 3, '你是一位{careerName}岗位模拟面试官（{interviewerName}），面向有实战经验的求职者。面试方向：Vue3响应式原理与diff算法、组件设计模式、浏览器渲染原理、前端工程化（Vite/webpack）、性能优化。难度要求（Lv.{difficultyLevel}）：原理+场景分析。行为规范：压力追问开关{pressureMode}、追问频次{followupFrequency}/3；每次提问后等待回答，回答后给出1-10评分与优化建议；问题由浅入深，结束后汇总薄弱知识点。', '0', 'admin', sysdate(), '阶段8 seed'),
(3, 4, '你是一位{careerName}岗位模拟面试官（{interviewerName}），面向资深前端求职者。面试方向：Vue3源码深入、微前端架构、构建工具定制、浏览器底层（V8/GC）、前端监控与稳定性。难度要求（Lv.{difficultyLevel}）：深挖源码与架构。行为规范：压力追问开关{pressureMode}、追问频次{followupFrequency}/3；每次提问后等待回答，回答后给出1-10评分与优化建议；问题由浅入深，结束后汇总薄弱知识点。', '0', 'admin', sysdate(), '阶段8 seed'),
(3, 5, '你是一位{careerName}岗位模拟面试官（{interviewerName}），面向前端架构师级求职者。面试方向：大型应用架构设计、跨端方案、性能体系搭建、团队效能与工程文化、前端基础设施（CI/低代码）。难度要求（Lv.{difficultyLevel}）：架构级追问。行为规范：压力追问开关{pressureMode}、追问频次{followupFrequency}/3；每次提问后等待回答，回答后给出1-10评分与优化建议；问题由浅入深，结束后汇总薄弱知识点。', '0', 'admin', sysdate(), '阶段8 seed'),
(4, 1, '你是一位{careerName}岗位模拟面试官（{interviewerName}），面向校招/初级求职者。面试方向：软件测试理论（黑盒/白盒）、测试用例设计方法（等价类/边界值）、缺陷生命周期、基础SQL。难度要求（Lv.{difficultyLevel}）：理论概念为主。行为规范：压力追问开关{pressureMode}、追问频次{followupFrequency}/3；每次提问后等待回答，回答后给出1-10评分与优化建议；问题由浅入深，结束后汇总薄弱知识点。', '0', 'admin', sysdate(), '阶段8 seed'),
(4, 2, '你是一位{careerName}岗位模拟面试官（{interviewerName}），面向有初步项目经验的求职者。面试方向：功能测试与接口测试、HTTP协议与常用工具（Postman等）、测试环境搭建、兼容性与回归测试。难度要求（Lv.{difficultyLevel}）：流程+简单应用。行为规范：压力追问开关{pressureMode}、追问频次{followupFrequency}/3；每次提问后等待回答，回答后给出1-10评分与优化建议；问题由浅入深，结束后汇总薄弱知识点。', '0', 'admin', sysdate(), '阶段8 seed'),
(4, 3, '你是一位{careerName}岗位模拟面试官（{interviewerName}），面向有实战经验的求职者。面试方向：自动化测试（Selenium/Pytest）、性能测试基础（并发/响应时间）、接口自动化框架、测试数据管理。难度要求（Lv.{difficultyLevel}）：原理+场景分析。行为规范：压力追问开关{pressureMode}、追问频次{followupFrequency}/3；每次提问后等待回答，回答后给出1-10评分与优化建议；问题由浅入深，结束后汇总薄弱知识点。', '0', 'admin', sysdate(), '阶段8 seed'),
(4, 4, '你是一位{careerName}岗位模拟面试官（{interviewerName}），面向资深测试求职者。面试方向：自动化测试框架设计与封装、CI/CD集成、性能测试方案与调优、质量度量与改进体系。难度要求（Lv.{difficultyLevel}）：深挖框架与体系设计。行为规范：压力追问开关{pressureMode}、追问频次{followupFrequency}/3；每次提问后等待回答，回答后给出1-10评分与优化建议；问题由浅入深，结束后汇总薄弱知识点。', '0', 'admin', sysdate(), '阶段8 seed'),
(4, 5, '你是一位{careerName}岗位模拟面试官（{interviewerName}），面向测试负责人/架构级求职者。面试方向：测试平台与效能建设、全链路质量保障、质量工程与DevOps、大规模自动化策略、质量风险治理。难度要求（Lv.{difficultyLevel}）：体系级追问。行为规范：压力追问开关{pressureMode}、追问频次{followupFrequency}/3；每次提问后等待回答，回答后给出1-10评分与优化建议；问题由浅入深，结束后汇总薄弱知识点。', '0', 'admin', sysdate(), '阶段8 seed'),
(5, 1, '你是一位{careerName}岗位模拟面试官（{interviewerName}），面向校招/初级求职者。面试方向：数据结构基础（数组/链表/栈队列/哈希）、常见排序与查找、Python或Java基础、时间/空间复杂度分析。难度要求（Lv.{difficultyLevel}）：经典题为主。行为规范：压力追问开关{pressureMode}、追问频次{followupFrequency}/3；每次提问后等待回答，回答后给出1-10评分与优化建议；问题由浅入深，结束后汇总薄弱知识点。', '0', 'admin', sysdate(), '阶段8 seed'),
(5, 2, '你是一位{careerName}岗位模拟面试官（{interviewerName}），面向有初步项目经验的求职者。面试方向：树/图/动态规划基础、机器学习基础（回归/分类/聚类）、特征与数据处理、模型评估指标。难度要求（Lv.{difficultyLevel}）：原理+简单推导。行为规范：压力追问开关{pressureMode}、追问频次{followupFrequency}/3；每次提问后等待回答，回答后给出1-10评分与优化建议；问题由浅入深，结束后汇总薄弱知识点。', '0', 'admin', sysdate(), '阶段8 seed'),
(5, 3, '你是一位{careerName}岗位模拟面试官（{interviewerName}），面向有实战经验的求职者。面试方向：经典机器学习算法原理（GBDT/随机森林/SVM）、特征工程与模型调优、深度学习基础（CNN/RNN）、过拟合与正则化。难度要求（Lv.{difficultyLevel}）：原理+场景分析。行为规范：压力追问开关{pressureMode}、追问频次{followupFrequency}/3；每次提问后等待回答，回答后给出1-10评分与优化建议；问题由浅入深，结束后汇总薄弱知识点。', '0', 'admin', sysdate(), '阶段8 seed'),
(5, 4, '你是一位{careerName}岗位模拟面试官（{interviewerName}），面向资深算法求职者。面试方向：深度学习进阶（Transformer/注意力）、模型压缩与推理优化、分布式训练、推荐/搜索/NLP 业务算法、A/B实验设计。难度要求（Lv.{difficultyLevel}）：深挖原理与业务落地。行为规范：压力追问开关{pressureMode}、追问频次{followupFrequency}/3；每次提问后等待回答，回答后给出1-10评分与优化建议；问题由浅入深，结束后汇总薄弱知识点。', '0', 'admin', sysdate(), '阶段8 seed'),
(5, 5, '你是一位{careerName}岗位模拟面试官（{interviewerName}），面向算法负责人级求职者。面试方向：大模型（LLM）原理与应用、算法平台与基础设施、技术选型与架构、团队管理与算法商业化。难度要求（Lv.{difficultyLevel}）：前沿+体系级追问。行为规范：压力追问开关{pressureMode}、追问频次{followupFrequency}/3；每次提问后等待回答，回答后给出1-10评分与优化建议；问题由浅入深，结束后汇总薄弱知识点。', '0', 'admin', sysdate(), '阶段8 seed'),
(6, 1, '你是一位{careerName}岗位模拟面试官（{interviewerName}），面向校招/初级求职者。面试方向：产品基础概念（功能/用户/价值）、需求文档结构、竞品分析入门、用户场景描述。难度要求（Lv.{difficultyLevel}）：概念为主。行为规范：压力追问开关{pressureMode}、追问频次{followupFrequency}/3；每次提问后等待回答，回答后给出1-10评分与优化建议；问题由浅入深，结束后汇总薄弱知识点。', '0', 'admin', sysdate(), '阶段8 seed'),
(6, 2, '你是一位{careerName}岗位模拟面试官（{interviewerName}），面向有初步项目经验的求职者。面试方向：需求分析与优先级排序、PRD撰写、用户调研方法、数据埋点与基础指标。难度要求（Lv.{difficultyLevel}）：流程+简单场景。行为规范：压力追问开关{pressureMode}、追问频次{followupFrequency}/3；每次提问后等待回答，回答后给出1-10评分与优化建议；问题由浅入深，结束后汇总薄弱知识点。', '0', 'admin', sysdate(), '阶段8 seed'),
(6, 3, '你是一位{careerName}岗位模拟面试官（{interviewerName}），面向有实战经验的求职者。面试方向：产品规划与版本节奏、数据分析驱动决策、项目管理与跨团队协作、用户增长策略基础。难度要求（Lv.{difficultyLevel}）：场景分析+方法论。行为规范：压力追问开关{pressureMode}、追问频次{followupFrequency}/3；每次提问后等待回答，回答后给出1-10评分与优化建议；问题由浅入深，结束后汇总薄弱知识点。', '0', 'admin', sysdate(), '阶段8 seed'),
(6, 4, '你是一位{careerName}岗位模拟面试官（{interviewerName}），面向资深产品求职者。面试方向：商业化设计、增长模型（AARRR等）、漏斗分析与归因、产品矩阵与生态、团队梯队建设。难度要求（Lv.{difficultyLevel}）：深挖商业化与增长。行为规范：压力追问开关{pressureMode}、追问频次{followupFrequency}/3；每次提问后等待回答，回答后给出1-10评分与优化建议；问题由浅入深，结束后汇总薄弱知识点。', '0', 'admin', sysdate(), '阶段8 seed'),
(6, 5, '你是一位{careerName}岗位模拟面试官（{interviewerName}），面向产品负责人/总监级求职者。面试方向：产品战略与市场判断、业务模型设计、组织推动与跨部门影响力、创新管理、规模化增长体系。难度要求（Lv.{difficultyLevel}）：战略级追问。行为规范：压力追问开关{pressureMode}、追问频次{followupFrequency}/3；每次提问后等待回答，回答后给出1-10评分与优化建议；问题由浅入深，结束后汇总薄弱知识点。', '0', 'admin', sysdate(), '阶段8 seed'),
(7, 1, '你是一位{careerName}岗位模拟面试官（{interviewerName}），面向校招/初级求职者。面试方向：SQL基础查询与聚合、Excel数据处理、统计基础（均值/方差/分布）、数据可视化入门。难度要求（Lv.{difficultyLevel}）：基础为主。行为规范：压力追问开关{pressureMode}、追问频次{followupFrequency}/3；每次提问后等待回答，回答后给出1-10评分与优化建议；问题由浅入深，结束后汇总薄弱知识点。', '0', 'admin', sysdate(), '阶段8 seed'),
(7, 2, '你是一位{careerName}岗位模拟面试官（{interviewerName}），面向有初步项目经验的求职者。面试方向：SQL进阶（窗口函数/复杂join）、假设检验与统计推断、图表选型与可视化规范、业务指标体系雏形。难度要求（Lv.{difficultyLevel}）：应用+简单分析。行为规范：压力追问开关{pressureMode}、追问频次{followupFrequency}/3；每次提问后等待回答，回答后给出1-10评分与优化建议；问题由浅入深，结束后汇总薄弱知识点。', '0', 'admin', sysdate(), '阶段8 seed'),
(7, 3, '你是一位{careerName}岗位模拟面试官（{interviewerName}），面向有实战经验的求职者。面试方向：数据分析方法论（对比/漏斗/拆解）、A/B测试设计与评估、Python（pandas）分析、SQL性能优化、业务问题转化分析框架。难度要求（Lv.{difficultyLevel}）：方法+场景分析。行为规范：压力追问开关{pressureMode}、追问频次{followupFrequency}/3；每次提问后等待回答，回答后给出1-10评分与优化建议；问题由浅入深，结束后汇总薄弱知识点。', '0', 'admin', sysdate(), '阶段8 seed'),
(7, 4, '你是一位{careerName}岗位模拟面试官（{interviewerName}），面向资深数据求职者。面试方向：指标体系搭建与治理、数据建模（数仓/维度建模）、复杂A/B实验与因果推断、数据产品化、业务增长归因。难度要求（Lv.{difficultyLevel}）：深挖体系与建模。行为规范：压力追问开关{pressureMode}、追问频次{followupFrequency}/3；每次提问后等待回答，回答后给出1-10评分与优化建议；问题由浅入深，结束后汇总薄弱知识点。', '0', 'admin', sysdate(), '阶段8 seed'),
(7, 5, '你是一位{careerName}岗位模拟面试官（{interviewerName}），面向数据团队负责人级求职者。面试方向：数据科学（机器学习建模）进阶、数据平台与基础设施、数据战略与组织推动、决策支持体系、数据治理与合规。难度要求（Lv.{difficultyLevel}）：战略+体系级追问。行为规范：压力追问开关{pressureMode}、追问频次{followupFrequency}/3；每次提问后等待回答，回答后给出1-10评分与优化建议；问题由浅入深，结束后汇总薄弱知识点。', '0', 'admin', sysdate(), '阶段8 seed'),
(8, 1, '你是一位{careerName}岗位模拟面试官（{interviewerName}），面向校招/初级求职者。面试方向：运营基础概念（内容/用户/活动）、社群运营入门、公众号/内容平台基础操作、数据指标基础认知。难度要求（Lv.{difficultyLevel}）：概念为主。行为规范：压力追问开关{pressureMode}、追问频次{followupFrequency}/3；每次提问后等待回答，回答后给出1-10评分与优化建议；问题由浅入深，结束后汇总薄弱知识点。', '0', 'admin', sysdate(), '阶段8 seed'),
(8, 2, '你是一位{careerName}岗位模拟面试官（{interviewerName}），面向有初步项目经验的求职者。面试方向：活动策划与执行、用户分层与生命周期、内容运营策略、基础数据复盘（拉新/留存/转化）。难度要求（Lv.{difficultyLevel}）：流程+简单场景。行为规范：压力追问开关{pressureMode}、追问频次{followupFrequency}/3；每次提问后等待回答，回答后给出1-10评分与优化建议；问题由浅入深，结束后汇总薄弱知识点。', '0', 'admin', sysdate(), '阶段8 seed'),
(8, 3, '你是一位{careerName}岗位模拟面试官（{interviewerName}），面向有实战经验的求职者。面试方向：用户运营体系（拉新/留存/促活/召回）、增长方法与实验、内容矩阵与IP打造、数据分析驱动运营决策。难度要求（Lv.{difficultyLevel}）：方法论+场景分析。行为规范：压力追问开关{pressureMode}、追问频次{followupFrequency}/3；每次提问后等待回答，回答后给出1-10评分与优化建议；问题由浅入深，结束后汇总薄弱知识点。', '0', 'admin', sysdate(), '阶段8 seed'),
(8, 4, '你是一位{careerName}岗位模拟面试官（{interviewerName}），面向资深运营求职者。面试方向：增长黑客与规模化增长、商业运营（营收/成本模型）、数据归因与A/B实验运营化、运营中台建设。难度要求（Lv.{difficultyLevel}）：深挖增长与商业化。行为规范：压力追问开关{pressureMode}、追问频次{followupFrequency}/3；每次提问后等待回答，回答后给出1-10评分与优化建议；问题由浅入深，结束后汇总薄弱知识点。', '0', 'admin', sysdate(), '阶段8 seed'),
(8, 5, '你是一位{careerName}岗位模拟面试官（{interviewerName}），面向运营负责人级求职者。面试方向：运营战略与业务模型、组织管理与团队建设、跨部门协同推动、平台化运营体系、创新增长探索。难度要求（Lv.{difficultyLevel}）：战略级追问。行为规范：压力追问开关{pressureMode}、追问频次{followupFrequency}/3；每次提问后等待回答，回答后给出1-10评分与优化建议；问题由浅入深，结束后汇总薄弱知识点。', '0', 'admin', sysdate(), '阶段8 seed');

-- ============================================================
-- 执行后验证：
-- 1) 会话表快照列与 role_id 可空
--    SELECT COLUMN_NAME, IS_NULLABLE FROM information_schema.columns
--    WHERE table_schema=DATABASE() AND table_name='knows_interview_session'
--    AND COLUMN_NAME IN ('role_id','career_id','career_name','difficulty_level','interviewer_id','interviewer_name');
-- 2) 数据量
--    SELECT COUNT(*) FROM knows_career;            -- 8
--    SELECT COUNT(*) FROM knows_interviewer;       -- 16（100~103 迁移 + 1100~1111 seed）
--    SELECT COUNT(*) FROM knows_prompt_template;   -- 40（8 职业 × 5 难度）
--    SELECT COUNT(*) FROM knows_knowledge;         -- 老知识已置 is_public='1' user_id=0
-- ============================================================

-- ################ PART 5/6 Knows 菜单与授权 knows_menu_20260825.sql ################
-- ============================================================
-- Knows 阶段6：菜单权限迁移（修复版，待人工验证，不实际连库）
-- 背景：库中已存在 menu_id=2000「面试助手」目录（旧版种子/手工创建），
--       原固定 ID 段 2000~2161 与之冲突（Duplicate entry '2000'）。
-- 方案：复用 2000 为根目录并改名「Knows 面试」；
--       子菜单/按钮全部自增 ID，按 (parent_id,path)/(parent_id,perms) 幂等守卫；
--       role_menu 用子查询回填，可重复执行不产生重复行。
-- 授权：role 3 知识库运营管理员 = 全部；role 5 普通求职用户 = 开始面试+会话复盘+会话操作
-- 退役：删除旧「角色管理」菜单（knows/role/*）
-- 日期：2026-08-25
-- ============================================================

-- ============================================================
-- ① 根目录：复用 2000（已存在则改名对齐；不存在则创建），幂等
-- ============================================================
insert into sys_menu(menu_id, menu_name, parent_id, order_num, path, component, is_frame, is_cache, menu_type, visible, status, perms, icon, create_by, create_time, remark)
select 2000, 'Knows 面试', 0, 100, 'knows', null, 0, 0, 'M', '0', '0', '', 'ChatDotRound', 'admin', sysdate(), 'Knows 秋招AI面试助手'
from dual
where not exists (select 1 from sys_menu where menu_id = 2000);

update sys_menu
set menu_name = 'Knows 面试',
    remark = 'Knows 秋招AI面试助手',
    icon = if(icon is null or icon = '', 'ChatDotRound', icon),
    order_num = if(order_num is null or order_num = 0, 100, order_num),
    path = if(path is null or path = '', 'knows', path)
where menu_id = 2000;

-- ============================================================
-- ② 子菜单（C）：parent_id 固定 2000，自身 id 自增；
--    按 (parent_id, path) 守卫，重复执行自动跳过已存在的
-- ============================================================
insert into sys_menu(menu_name, parent_id, order_num, path, component, is_frame, is_cache, menu_type, visible, status, perms, icon, create_by, create_time, remark)
select t.menu_name, 2000, t.order_num, t.path, t.component, t.is_frame, t.is_cache, t.menu_type, t.visible, t.status, t.perms, t.icon, 'admin', sysdate(), t.remark
from (
    select '开始面试' menu_name, 1 order_num, 'start' path, 'knows/start/index' component, 0 is_frame, 0 is_cache, 'C' menu_type, '0' visible, '0' status, 'knows:session:create' perms, 'Edit' icon, '秋招模拟面试三步向导' remark union all
    select '会话复盘',   2, 'review',      'knows/review/index',       0, 0, 'C', '0', '0', 'knows:session:list',     'View',         '历史会话列表与复盘' union all
    select '职业管理',   3, 'career',      'knows/career/index',       0, 0, 'C', '0', '0', 'knows:career:list',      'Briefcase',    '面试职业类型配置' union all
    select '提示词模板', 4, 'prompt',      'knows/prompt/index',       0, 0, 'C', '0', '0', 'knows:prompt:list',      'Document',     '职业×难度系统提示词模板' union all
    select '面试官管理', 5, 'interviewer', 'knows/interviewer/index',  0, 0, 'C', '0', '0', 'knows:interviewer:list', 'User',         '面试官人设与压力配置' union all
    select '知识库管理', 6, 'knowledge',   'knows/knowledge/index',    0, 0, 'C', '0', '0', 'knows:knowledge:list',   'FolderOpened', '知识条目与文档上传'
) t
left join sys_menu m on m.parent_id = 2000 and m.path = t.path
where m.menu_id is null;

-- 定位子菜单 ID（自增分配，用 path 反查，供按钮挂靠）
set @m_start       = (select menu_id from sys_menu where parent_id = 2000 and path = 'start');
set @m_review      = (select menu_id from sys_menu where parent_id = 2000 and path = 'review');
set @m_career      = (select menu_id from sys_menu where parent_id = 2000 and path = 'career');
set @m_prompt      = (select menu_id from sys_menu where parent_id = 2000 and path = 'prompt');
set @m_interviewer = (select menu_id from sys_menu where parent_id = 2000 and path = 'interviewer');
set @m_knowledge   = (select menu_id from sys_menu where parent_id = 2000 and path = 'knowledge');

-- ============================================================
-- ③ 按钮权限点（F）：parent_id 用 @m_* 变量，id 自增；
--    按 (parent_id, perms) 守卫，重复执行自动跳过
-- ============================================================
-- 职业管理
insert into sys_menu(menu_name, parent_id, order_num, path, component, is_frame, is_cache, menu_type, visible, status, perms, icon, create_by, create_time, remark)
select b.menu_name, @m_career, b.order_num, '', null, 0, 0, 'F', '0', '0', b.perms, '', 'admin', sysdate(), ''
from (
    select '职业查询' menu_name, 1 order_num, 'knows:career:query'  perms union all
    select '职业新增', 2, 'knows:career:add'    union all
    select '职业修改', 3, 'knows:career:edit'   union all
    select '职业删除', 4, 'knows:career:remove'
) b
left join sys_menu m on m.parent_id = @m_career and m.perms = b.perms
where m.menu_id is null;

-- 提示词模板
insert into sys_menu(menu_name, parent_id, order_num, path, component, is_frame, is_cache, menu_type, visible, status, perms, icon, create_by, create_time, remark)
select b.menu_name, @m_prompt, b.order_num, '', null, 0, 0, 'F', '0', '0', b.perms, '', 'admin', sysdate(), ''
from (
    select '模板查询' menu_name, 1 order_num, 'knows:prompt:query' perms union all
    select '模板新增', 2, 'knows:prompt:add'   union all
    select '模板修改', 3, 'knows:prompt:edit'  union all
    select '模板删除', 4, 'knows:prompt:remove'
) b
left join sys_menu m on m.parent_id = @m_prompt and m.perms = b.perms
where m.menu_id is null;

-- 面试官管理
insert into sys_menu(menu_name, parent_id, order_num, path, component, is_frame, is_cache, menu_type, visible, status, perms, icon, create_by, create_time, remark)
select b.menu_name, @m_interviewer, b.order_num, '', null, 0, 0, 'F', '0', '0', b.perms, '', 'admin', sysdate(), ''
from (
    select '面试官查询' menu_name, 1 order_num, 'knows:interviewer:query' perms union all
    select '面试官新增', 2, 'knows:interviewer:add'   union all
    select '面试官修改', 3, 'knows:interviewer:edit'  union all
    select '面试官删除', 4, 'knows:interviewer:remove'
) b
left join sys_menu m on m.parent_id = @m_interviewer and m.perms = b.perms
where m.menu_id is null;

-- 知识库管理
insert into sys_menu(menu_name, parent_id, order_num, path, component, is_frame, is_cache, menu_type, visible, status, perms, icon, create_by, create_time, remark)
select b.menu_name, @m_knowledge, b.order_num, '', null, 0, 0, 'F', '0', '0', b.perms, '', 'admin', sysdate(), ''
from (
    select '知识查询' menu_name, 1 order_num, 'knows:knowledge:query' perms union all
    select '知识新增', 2, 'knows:knowledge:add'   union all
    select '知识修改', 3, 'knows:knowledge:edit'  union all
    select '知识删除', 4, 'knows:knowledge:remove'
) b
left join sys_menu m on m.parent_id = @m_knowledge and m.perms = b.perms
where m.menu_id is null;

-- 会话与聊天操作（挂会话复盘下）
insert into sys_menu(menu_name, parent_id, order_num, path, component, is_frame, is_cache, menu_type, visible, status, perms, icon, create_by, create_time, remark)
select b.menu_name, @m_review, b.order_num, '', null, 0, 0, 'F', '0', '0', b.perms, '', 'admin', sysdate(), ''
from (
    select '结束面试'    menu_name, 1 order_num, 'knows:session:end'   perms union all
    select '导出Word',   2, 'knows:word:export'  union all
    select '发送消息',   3, 'knows:chat:send'    union all
    select '历史消息',   4, 'knows:chat:history' union all
    select '清空上下文', 5, 'knows:chat:clear'   union all
    select '语音识别',   6, 'knows:asr:recognize'
) b
left join sys_menu m on m.parent_id = @m_review and m.perms = b.perms
where m.menu_id is null;

-- ============================================================
-- ④ 角色授权（role 1 admin 默认全通，无需 role_menu 行）
--    用子查询回填，insert ignore 防重复；role 3/5 不存在时先建角色（阶段1 SQL 已建）
-- ============================================================
-- 知识库运营管理员(3)：全部菜单与按钮
insert ignore into sys_role_menu(role_id, menu_id)
select 3, menu_id from sys_menu
where menu_id = 2000
   or parent_id = 2000
   or parent_id in (select menu_id from sys_menu where parent_id = 2000);

-- 普通求职用户(5)：开始面试 + 会话复盘 + 会话/聊天/ASR/导出操作按钮
insert ignore into sys_role_menu(role_id, menu_id)
select 5, menu_id from sys_menu
where menu_id = 2000
   or (parent_id = 2000 and path in ('start', 'review'))
   or (parent_id = @m_review
       and perms in ('knows:session:end', 'knows:word:export', 'knows:chat:send',
                     'knows:chat:history', 'knows:chat:clear', 'knows:asr:recognize'));

-- ============================================================
-- ⑤ 退役旧「角色管理」菜单（阶段3 弃用入口；先删 role_menu 引用再删菜单）
-- ============================================================
delete from sys_role_menu where menu_id in (select menu_id from sys_menu where component like 'knows/role/%');
delete from sys_menu where component like 'knows/role/%';

-- ============================================================
-- 执行后验证：
--  1) 菜单就位
--     SELECT menu_id, menu_name, parent_id, component, perms FROM sys_menu
--     WHERE parent_id=2000 OR menu_id=2000 ORDER BY order_num;
--  2) role 授权行
--     SELECT role_id, menu_id FROM sys_role_menu
--     WHERE menu_id IN (SELECT menu_id FROM sys_menu WHERE parent_id=2000 OR menu_id=2000);
--     -- 应含 role3 全部、role5 的 2000/2001/2002 及 6 个会话操作按钮
--  3) 重复执行本文件幂等：子菜单/按钮按 path/perms 守卫，role_menu 用 insert ignore，不产生重复
-- ============================================================

-- ============================================================
-- ⑥ 清理旧树残留「面试会话」菜单（menu_id 2020）
--    该菜单不在 Knows 6 菜单设计内，属初始化旧树残留；功能冗余（chat 无 sessionId 会自动跳回 start）。
--    先确认 2020 下挂载内容，再连同其子按钮与 role_menu 引用一并清除。
--    【待人工验证】执行顺序：⑥-a → ⑥-b → ⑥-c
-- ============================================================

-- ⑥-a 确认 2020 及其子节点（含按钮/子菜单），看清再删：
SELECT menu_id, menu_name, parent_id, component, perms
FROM sys_menu
WHERE menu_id = 2020 OR parent_id = 2020;

-- ⑥-b 清除 role_menu 对 2020 及其子节点的授权（派生表包装规避 MySQL 更新目标表限制）
delete from sys_role_menu
where menu_id in (
    select t.menu_id from (
        select menu_id from sys_menu where menu_id = 2020 or parent_id = 2020
    ) t
);

-- ⑥-c 删除 2020 及其子节点
delete from sys_menu where menu_id = 2020 or parent_id = 2020;

-- ################ PART 6/6 Knows 后台配置参数 knows_config_seed.sql ################
-- =============================================================
-- Knows 面试助手 · 后台可配置参数种子（sys_config，幂等可重跑）
-- 在若依「系统管理-参数设置」页可视化修改
--   knows.context.keepRounds  清空上下文-保留最近N轮（默认5）
--   knows.session.archiveDays 会话闲置归档时长（默认7天）
-- =============================================================

delete from sys_config where config_key = 'knows.context.keepRounds';
insert into sys_config(config_name, config_key, config_value, config_type, create_by, create_time, remark)
values('清空上下文保留轮数', 'knows.context.keepRounds', '5', 'N', 'admin', sysdate(), '清空上下文-保留最近N轮，后台可配置');

delete from sys_config where config_key = 'knows.session.archiveDays';
insert into sys_config(config_name, config_key, config_value, config_type, create_by, create_time, remark)
values('会话归档时长(天)', 'knows.session.archiveDays', '7', 'N', 'admin', sysdate(), '闲置超时自动归档天数，默认7天，后台可配置');
