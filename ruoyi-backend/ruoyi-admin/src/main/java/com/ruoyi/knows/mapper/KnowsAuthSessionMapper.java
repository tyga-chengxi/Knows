package com.ruoyi.knows.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.ruoyi.knows.domain.KnowsAuthSession;
import org.apache.ibatis.annotations.Param;

import java.util.Date;
import java.util.List;

public interface KnowsAuthSessionMapper extends BaseMapper<KnowsAuthSession> {

    KnowsAuthSession selectByRefreshHash(@Param("refreshHash") String refreshHash);

    KnowsAuthSession selectByPrevRefreshHash(@Param("refreshHash") String refreshHash);

    List<KnowsAuthSession> selectActiveByUserId(@Param("userId") Long userId, @Param("now") Date now);

    int rotateRefreshHash(@Param("sessionId") String sessionId,
                          @Param("expectedHash") String expectedHash,
                          @Param("newHash") String newHash,
                          @Param("newExpiresAt") Date newExpiresAt,
                          @Param("lastSeenAt") Date lastSeenAt);

    int revokeBySession(@Param("sessionId") String sessionId,
                        @Param("userId") Long userId,
                        @Param("reason") String reason,
                        @Param("revokedAt") Date revokedAt);

    int revokeByFamily(@Param("refreshFamilyId") String refreshFamilyId,
                       @Param("reason") String reason,
                       @Param("revokedAt") Date revokedAt);

    int revokeAllByUser(@Param("userId") Long userId,
                        @Param("reason") String reason,
                        @Param("revokedAt") Date revokedAt);
}
