package com.ruoyi.knows.service;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.service.IService;
import com.ruoyi.knows.domain.KnowsCareer;

import java.util.List;

/**
 * @author 太馨元
 * @description TODO
 * @date 2026-08-24 14:37
 */
public interface KnowsCareerService extends IService<KnowsCareer>
{

    /*用户端可选职业*/
    List<KnowsCareer> selectAvailableCareers();

    /*管理端分页*/
    IPage<KnowsCareer> pageCareers(int pageNum,int pageSize,KnowsCareer query);

    /*查询*/
    KnowsCareer selectCareerById(Long id);

    /*新增职业*/
    int insertCareer(KnowsCareer knowsCareer);

    /*编辑职业*/
    int updateCareer(KnowsCareer knowsCareer);

    /*删除(级联软删除模板/面试官，知识解绑职业，未结束会话拦截)*/
    int deleteCareerById(Long careerId);

    /*职业状态编辑*/
    int updateCareerStatus(KnowsCareer career);
}
