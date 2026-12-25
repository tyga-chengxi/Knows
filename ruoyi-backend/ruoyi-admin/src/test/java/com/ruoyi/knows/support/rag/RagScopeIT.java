package com.ruoyi.knows.support.rag;

import com.ruoyi.common.core.domain.model.LoginUser;
import com.ruoyi.knows.domain.KnowsKnowledge;
import com.ruoyi.knows.service.rag.HybridRetriever;
import com.ruoyi.knows.support.AbstractIsolatedDbIT;
import com.ruoyi.knows.support.factories.KnowledgeFactory;
import com.ruoyi.knows.support.factories.TestUserFactory;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * L2 独立隔离库：RAG 召回范围只允许「公开 or 本人」，且过滤停用与不匹配职业的公开知识。
 * 测试替身 EmbeddingModel 抛错，验证降级为纯关键词路径仍可召回。
 */
class RagScopeIT extends AbstractIsolatedDbIT {

    @Autowired
    private HybridRetriever hybridRetriever;
    @Autowired
    private TestUserFactory userFactory;
    @Autowired
    private KnowledgeFactory knowledgeFactory;

    @Test
    void retrieveOnlyReturnsPublicOrOwnActiveKnowledge() {
        LoginUser userA = userFactory.createUser(5L);
        LoginUser userB = userFactory.createUser(5L);

        KnowsKnowledge publicKnowledge = knowledgeFactory.createPublic(
                userB.getUserId(), "RedisCachePublic", "RedisCache public content");
        KnowsKnowledge privateOwn = knowledgeFactory.createPrivate(
                userA.getUserId(), "RedisCacheOwn", "RedisCache own content");
        KnowsKnowledge privateOther = knowledgeFactory.createPrivate(
                userB.getUserId(), "RedisCachePrivateOther", "RedisCache hidden content");
        KnowsKnowledge disabledPublic = knowledgeFactory.create(
                userB.getUserId(), "RedisCacheDisabled", "RedisCache disabled content",
                null, "1", null, "1");

        HybridRetriever.RetrievalResult result = hybridRetriever.retrieve(
                "RedisCache", userA.getUserId(), null, 0, false);

        Set<Long> ids = extractIds(result);
        assertThat(ids).contains(publicKnowledge.getKnowledgeId(), privateOwn.getKnowledgeId());
        assertThat(ids).doesNotContain(privateOther.getKnowledgeId(), disabledPublic.getKnowledgeId());
        assertThat(result.reranked()).isFalse();
    }

    @Test
    void retrieveFiltersPublicKnowledgeByCareerButKeepsOwnKnowledge() {
        LoginUser userA = userFactory.createUser(5L);
        LoginUser userB = userFactory.createUser(5L);

        KnowsKnowledge publicCareer1 = knowledgeFactory.create(
                userB.getUserId(), "JdbcTxPublicCareer1", "JdbcTx content one",
                null, "1", 1L, "0");
        KnowsKnowledge publicCareer2 = knowledgeFactory.create(
                userB.getUserId(), "JdbcTxPublicCareer2", "JdbcTx content two",
                null, "1", 2L, "0");
        KnowsKnowledge publicNoCareer = knowledgeFactory.create(
                userB.getUserId(), "JdbcTxPublicNoCareer", "JdbcTx content three",
                null, "1", null, "0");
        KnowsKnowledge ownOtherCareer = knowledgeFactory.create(
                userA.getUserId(), "JdbcTxOwnCareer2", "JdbcTx own content",
                null, "0", 2L, "0");

        HybridRetriever.RetrievalResult result = hybridRetriever.retrieve(
                "JdbcTx", userA.getUserId(), 1L, 0, false);

        Set<Long> ids = extractIds(result);
        assertThat(ids).contains(publicCareer1.getKnowledgeId(), publicNoCareer.getKnowledgeId(),
                ownOtherCareer.getKnowledgeId());
        assertThat(ids).doesNotContain(publicCareer2.getKnowledgeId());
    }

    private Set<Long> extractIds(HybridRetriever.RetrievalResult result) {
        List<Map<String, Object>> items = result.items();
        return items.stream()
                .map(item -> ((Number) item.get("knowledgeId")).longValue())
                .collect(Collectors.toSet());
    }
}
