package com.ruoyi.knows.service.impl;

import cn.hutool.crypto.digest.DigestUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.ruoyi.common.utils.StringUtils;
import com.ruoyi.knows.domain.KnowsUserMemory;
import com.ruoyi.knows.mapper.KnowsUserMemoryMapper;
import com.ruoyi.knows.service.IKnowsUserMemoryService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;

/**
 * 用户长期记忆实现
 *
 * 去重策略：内容做 md5 指纹，靠 (user_id, career_id, memory_type, content_hash) 唯一键拦重复，
 * 捕获 DuplicateKeyException 后静默跳过 —— 不用"先查后插"，避免并发下的竞态。
 *
 * 注入上限严格控制在 500 字，且与 4000 字的对话历史预算互相独立，
 * 防止长期记忆把当场的上下文挤掉（这正是分层记忆需要"分预算"的原因）。
 *
 * @author ruoyi
 */
@Slf4j
@Service
public class KnowsUserMemoryServiceImpl implements IKnowsUserMemoryService {

    /** 单条记忆长度上限（入库前截断，列宽 500） */
    private static final int CONTENT_MAX_CHARS = 200;
    /** 拼装 Prompt 段的字符上限（独立预算） */
    private static final int SNIPPET_MAX_CHARS = 500;
    /** 每次注入取用的记忆条数上限 */
    private static final int SNIPPET_MAX_ITEMS = 6;
    /** 单次批量沉淀的条数上限 */
    private static final int UPSERT_MAX_ITEMS = 20;

    private final KnowsUserMemoryMapper memoryMapper;

    public KnowsUserMemoryServiceImpl(KnowsUserMemoryMapper memoryMapper) {
        this.memoryMapper = memoryMapper;
    }

    @Override
    public int upsert(Long userId, Long careerId, String memoryType, String sourceType, String sourceId,
                      List<String> contents) {
        if (userId == null || contents == null || contents.isEmpty()) {
            return 0;
        }
        int inserted = 0;
        int guard = 0;
        for (String raw : contents) {
            if (guard++ >= UPSERT_MAX_ITEMS) {
                break;
            }
            String content = normalize(raw);
            if (content == null) {
                continue;
            }
            KnowsUserMemory memory = new KnowsUserMemory();
            memory.setUserId(userId);
            memory.setCareerId(careerId);
            memory.setMemoryType(memoryType);
            memory.setContent(content);
            memory.setContentHash(DigestUtil.md5Hex(content));
            memory.setSourceType(sourceType);
            memory.setSourceId(sourceId);
            memory.setHitCount(0);
            memory.setStatus("0");
            // 注意：唯一键含 career_id，而 MySQL 唯一索引对 NULL 不去重（NULL 互不相等），
            // 因此 careerId 为空时走"通用记忆"分支：先查再插，避免同一通用要点无限堆积。
            if (careerId == null) {
                Long dup = memoryMapper.selectCount(new LambdaQueryWrapper<KnowsUserMemory>()
                        .eq(KnowsUserMemory::getUserId, userId)
                        .eq(KnowsUserMemory::getMemoryType, memoryType)
                        .eq(KnowsUserMemory::getContentHash, memory.getContentHash())
                        .isNull(KnowsUserMemory::getCareerId));
                if (dup != null && dup > 0) {
                    continue;
                }
            }
            try {
                memoryMapper.insert(memory);
                inserted++;
            } catch (DuplicateKeyException e) {
                // 已存在同一要点（并发或重复沉淀），跳过
            }
        }
        if (inserted > 0) {
            log.info("[长期记忆] 沉淀 {} 条 userId={} type={} source={}", inserted, userId, memoryType, sourceType);
        }
        return inserted;
    }

    @Override
    public String buildMemorySnippet(Long userId, Long careerId) {
        if (userId == null) {
            return "";
        }
        List<KnowsUserMemory> memories = memoryMapper.selectList(new LambdaQueryWrapper<KnowsUserMemory>()
                .eq(KnowsUserMemory::getUserId, userId)
                .eq(KnowsUserMemory::getStatus, "0")
                .and(w -> {
                    if (careerId == null) {
                        w.isNull(KnowsUserMemory::getCareerId);
                    } else {
                        w.isNull(KnowsUserMemory::getCareerId)
                                .or().eq(KnowsUserMemory::getCareerId, careerId);
                    }
                })
                .orderByDesc(KnowsUserMemory::getMemoryId)
                .last("LIMIT " + SNIPPET_MAX_ITEMS));
        if (memories.isEmpty()) {
            return "";
        }

        StringBuilder weak = new StringBuilder();
        StringBuilder skill = new StringBuilder();
        List<Long> usedIds = new ArrayList<>();
        int total = 0;
        for (KnowsUserMemory m : memories) {
            String line = m.getContent();
            if (StringUtils.isBlank(line)) {
                continue;
            }
            boolean isSkill = TYPE_SKILL.equals(m.getMemoryType());
            int extra = line.length() + 1;
            if (total + extra > SNIPPET_MAX_CHARS) {
                break;
            }
            total += extra;
            usedIds.add(m.getMemoryId());
            if (isSkill) {
                skill.append(skill.length() > 0 ? "、" : "").append(line);
            } else {
                weak.append(weak.length() > 0 ? "；" : "").append(line);
            }
        }
        if (total == 0) {
            return "";
        }

        StringBuilder snippet = new StringBuilder();
        if (weak.length() > 0) {
            snippet.append("历史薄弱点：").append(weak);
        }
        if (skill.length() > 0) {
            if (snippet.length() > 0) {
                snippet.append("\n");
            }
            snippet.append("简历技能画像：").append(skill);
        }
        touchHit(usedIds);
        return snippet.toString();
    }

    @Override
    public List<KnowsUserMemory> listMine(Long userId, int limit) {
        int n = limit <= 0 ? 50 : Math.min(limit, 200);
        return memoryMapper.selectList(new LambdaQueryWrapper<KnowsUserMemory>()
                .eq(KnowsUserMemory::getUserId, userId)
                .orderByDesc(KnowsUserMemory::getMemoryId)
                .last("LIMIT " + n));
    }

    /** 回写"被使用"计数（失败不影响主流程） */
    private void touchHit(List<Long> ids) {
        if (ids.isEmpty()) {
            return;
        }
        try {
            memoryMapper.update(null, new LambdaUpdateWrapper<KnowsUserMemory>()
                    .in(KnowsUserMemory::getMemoryId, ids)
                    .setSql("hit_count = ifnull(hit_count, 0) + 1")
                    .set(KnowsUserMemory::getLastHitAt, new Date()));
        } catch (Exception e) {
            log.warn("[长期记忆] 命中计数回写失败: {}", e.getMessage());
        }
    }

    /** 归一化：去列表符号、去首尾空白、超长截断；无效内容返回 null */
    private String normalize(String raw) {
        if (raw == null) {
            return null;
        }
        String content = raw.replaceAll("^\\s*([-*+]|\\d+[.、)])\\s*", "").trim();
        if (content.isEmpty()) {
            return null;
        }
        return content.length() > CONTENT_MAX_CHARS ? content.substring(0, CONTENT_MAX_CHARS) : content;
    }
}
