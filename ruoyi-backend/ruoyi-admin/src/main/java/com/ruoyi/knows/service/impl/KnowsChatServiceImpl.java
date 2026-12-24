package com.ruoyi.knows.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.ruoyi.common.utils.StringUtils;
import com.ruoyi.knows.common.KnowsIntent;
import com.ruoyi.knows.domain.KnowsChatRecord;
import com.ruoyi.knows.mapper.KnowsChatRecordMapper;
import com.ruoyi.knows.service.IKnowsChatService;
import com.ruoyi.system.service.ISysConfigService;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

@Service
public class KnowsChatServiceImpl implements IKnowsChatService {

    /** 后台可配置：清空上下文-保留最近N轮（sys_config 键，默认5） */
    public static final String CONFIG_KEEP_ROUNDS = "knows.context.keepRounds";
    /** 配置缺省/非法时回退默认值 */
    private static final int DEFAULT_KEEP_ROUNDS = 5;

    private final KnowsChatRecordMapper chatMapper;
    private final ISysConfigService sysConfigService;

    public KnowsChatServiceImpl(KnowsChatRecordMapper chatMapper, ISysConfigService sysConfigService) {
        this.chatMapper = chatMapper;
        this.sysConfigService = sysConfigService;
    }

    @Override
    public List<KnowsChatRecord> getHistory(String sessionId) {
        return chatMapper.selectList(new LambdaQueryWrapper<KnowsChatRecord>()
                .eq(KnowsChatRecord::getSessionId, sessionId)
                .orderByAsc(KnowsChatRecord::getRoundNum)
                .orderByAsc(KnowsChatRecord::getRecordId));
    }

    @Override
    public List<KnowsChatRecord> getReviewHistory(String sessionId) {
        return chatMapper.selectList(new LambdaQueryWrapper<KnowsChatRecord>()
                .eq(KnowsChatRecord::getSessionId, sessionId)
                .and(w -> w.isNull(KnowsChatRecord::getIntent)
                        .or().notIn(KnowsChatRecord::getIntent, KnowsIntent.CONTEXT_EXCLUDED))
                .orderByAsc(KnowsChatRecord::getRoundNum)
                .orderByAsc(KnowsChatRecord::getRecordId));
    }

    @Override
    public PromptHistory getPromptHistory(String sessionId, int budgetChars, int maxRounds) {
        if (maxRounds <= 0) {
            maxRounds = 1;
        }
        // 单次倒序查询最近若干轮：每轮至多 2 行（u/a）+ 边界安全余量 +2，防半轮被 LIMIT 切掉
        int limit = Math.max(2, maxRounds * 2 + 2);
        List<KnowsChatRecord> desc = chatMapper.selectList(new LambdaQueryWrapper<KnowsChatRecord>()
                .eq(KnowsChatRecord::getSessionId, sessionId)
                // 闲聊不进上下文（intent 为 NULL 的老数据放行，向后兼容）
                .and(w -> w.isNull(KnowsChatRecord::getIntent)
                        .or().notIn(KnowsChatRecord::getIntent, KnowsIntent.CONTEXT_EXCLUDED))
                .orderByDesc(KnowsChatRecord::getRoundNum)
                .orderByDesc(KnowsChatRecord::getRecordId)
                .last("LIMIT " + limit));
        if (desc.isEmpty()) {
            return new PromptHistory(List.of(), 0);
        }
        // DB 真实最大轮号（无论后续如何截断都取首行，供下一轮 newRound 自增）
        int actualMaxRound = desc.get(0).getRoundNum();

        // 内存按轮分组（desc 已按轮降序，天然连续），记录每轮内容字符数
        List<List<KnowsChatRecord>> roundGroups = new ArrayList<>();
        List<Integer> roundChars = new ArrayList<>();
        int lastRound = -1;
        for (KnowsChatRecord r : desc) {
            int rn = r.getRoundNum();
            if (roundGroups.isEmpty() || rn != lastRound) {
                roundGroups.add(new ArrayList<>());
                roundChars.add(0);
                lastRound = rn;
            }
            int idx = roundGroups.size() - 1;
            roundGroups.get(idx).add(r);
            if (r.getContent() != null) {
                roundChars.set(idx, roundChars.get(idx) + r.getContent().length());
            }
        }

        // 预算截取：自最新整轮纳入，至少保留最新 1 轮；累计超预算即停（更旧轮不纳入）
        int take = 1;
        int used = roundChars.get(0);
        while (take < roundGroups.size() && used + roundChars.get(take) <= budgetChars) {
            used += roundChars.get(take);
            take++;
        }

        // 反转成时间升序：轮从旧到新、组内记录从 u 到 a（原始单行轮 u/a 均整轮保留，不丢弃）
        List<KnowsChatRecord> messages = new ArrayList<>();
        for (int gi = take - 1; gi >= 0; gi--) {
            List<KnowsChatRecord> g = roundGroups.get(gi);
            for (int ri = g.size() - 1; ri >= 0; ri--) {
                messages.add(g.get(ri));
            }
        }
        return new PromptHistory(messages, actualMaxRound);
    }

    @Override
    public Long insertRecord(KnowsChatRecord record) {
        chatMapper.insert(record);
        // MyBatis-Plus insert 后自增主键已回填实体
        return record.getRecordId();
    }

    @Override
    public void clearContext(String sessionId, String mode, Integer keepRounds) {
        if ("all".equals(mode)) {
            chatMapper.delete(new LambdaQueryWrapper<KnowsChatRecord>()
                    .eq(KnowsChatRecord::getSessionId, sessionId));
            return;
        }
        // recent：保留最近N轮，删除更早的；N 未传/非法时取后台配置（knows.context.keepRounds，默认5）
        if (keepRounds == null || keepRounds <= 0) {
            keepRounds = resolveKeepRounds();
        }
        List<KnowsChatRecord> all = getHistory(sessionId);
        int maxRound = all.isEmpty() ? 0 : all.get(all.size() - 1).getRoundNum();
        int keepFrom = Math.max(1, maxRound - keepRounds + 1);
        chatMapper.delete(new LambdaQueryWrapper<KnowsChatRecord>()
                .eq(KnowsChatRecord::getSessionId, sessionId)
                .lt(KnowsChatRecord::getRoundNum, keepFrom));
    }

    /** 从 sys_config 读取保留轮数；未配置或非法回退默认5 */
    private int resolveKeepRounds() {
        String val = sysConfigService.selectConfigByKey(CONFIG_KEEP_ROUNDS);
        if (StringUtils.isNotBlank(val)) {
            try {
                int n = Integer.parseInt(val.trim());
                if (n > 0) {
                    return n;
                }
            } catch (NumberFormatException ignored) {
                // 非法配置值 → 回退默认
            }
        }
        return DEFAULT_KEEP_ROUNDS;
    }
}
