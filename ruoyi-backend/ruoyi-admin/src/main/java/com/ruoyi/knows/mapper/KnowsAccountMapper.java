package com.ruoyi.knows.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.ruoyi.knows.domain.KnowsAccount;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

public interface KnowsAccountMapper extends BaseMapper<KnowsAccount> {

    @Update("UPDATE knows_account SET token_version = token_version + 1, update_time = NOW() "
            + "WHERE user_id = #{userId} AND del_flag = '0'")
    int incrementTokenVersion(@Param("userId") Long userId);
}
