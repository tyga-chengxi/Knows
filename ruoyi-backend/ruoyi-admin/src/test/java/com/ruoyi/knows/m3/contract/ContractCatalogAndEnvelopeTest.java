package com.ruoyi.knows.m3.contract;

import com.ruoyi.knows.ai.gateway.AiBudgetExceededException;
import com.ruoyi.knows.ai.gateway.AiGatewayException;
import com.ruoyi.knows.ai.gateway.AiMidStreamException;
import com.ruoyi.knows.common.logging.TraceIds;
import com.ruoyi.knows.contract.ApiErrorResponse;
import com.ruoyi.knows.contract.KnowsBizException;
import com.ruoyi.knows.contract.KnowsContractExceptionHandler;
import com.ruoyi.knows.contract.KnowsErrorCode;
import com.ruoyi.knows.contract.OpenApiDeterministicCustomizer;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.PathItem;
import io.swagger.v3.oas.models.Paths;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.tags.Tag;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * M3 L1 纯逻辑测试：错误码目录完整性、契约异常信封映射与确定性 OpenAPI 排序稳定性。
 */
class ContractCatalogAndEnvelopeTest {

    private final KnowsContractExceptionHandler handler = new KnowsContractExceptionHandler();

    @AfterEach
    void clearTrace() {
        TraceIds.clear();
    }

    @Test
    void errorCatalog_everyCodeShouldHaveValidStatusAndChineseMessage() {
        assertTrue(KnowsErrorCode.values().length >= 20);
        for (KnowsErrorCode item : KnowsErrorCode.values()) {
            assertNotNull(item.code());
            assertTrue(item.code().matches("^[A-Z][A-Z0-9_]+$"), "错误码命名非法: " + item.code());
            assertTrue(item.httpStatus() >= 200 && item.httpStatus() <= 599);
            assertNotNull(item.userMessage());
            assertFalse(item.userMessage().isBlank());
            assertSame(item, KnowsErrorCode.fromCode(item.code()));
            assertTrue(KnowsErrorCode.isRegistered(item.code()));
        }
        assertSame(KnowsErrorCode.INTERNAL_ERROR, KnowsErrorCode.fromCode("UNKNOWN_GHOST_CODE"));
        assertFalse(KnowsErrorCode.isRegistered("UNKNOWN_GHOST_CODE"));
    }

    @Test
    void exceptionHandler_shouldMapBizAndAiExceptionsToSemanticHttpStatusAndTraceId() {
        TraceIds.set("trace-m3-001");

        ResponseEntity<ApiErrorResponse> bizRes = handler.handleKnowsBiz(
                new KnowsBizException(KnowsErrorCode.AUTH_REFRESH_REPLAY));
        assertEquals(401, bizRes.getStatusCode().value());
        assertNotNull(bizRes.getBody());
        assertEquals("AUTH_REFRESH_REPLAY", bizRes.getBody().code());
        assertEquals("trace-m3-001", bizRes.getBody().traceId());

        ResponseEntity<ApiErrorResponse> budgetRes = handler.handleBudgetExceeded(
                new AiBudgetExceededException("daily", 50_000_000L, 50_000_000L));
        assertEquals(429, budgetRes.getStatusCode().value());
        assertEquals("AI_BUDGET_EXCEEDED", budgetRes.getBody().code());

        ResponseEntity<ApiErrorResponse> midRes = handler.handleMidStream(
                new AiMidStreamException("broken", "dashscope", "qwen-max", 42, new RuntimeException("eof")));
        assertEquals(502, midRes.getStatusCode().value());
        assertEquals("AI_MID_STREAM_FAILED", midRes.getBody().code());

        ResponseEntity<ApiErrorResponse> gwRes = handler.handleAiGateway(
                new AiGatewayException(AiGatewayException.CODE_UPSTREAM_UNAVAILABLE, "down", true, 503));
        assertEquals(503, gwRes.getStatusCode().value());
        assertEquals("AI_UPSTREAM_UNAVAILABLE", gwRes.getBody().code());
    }

    @Test
    void openApiDeterministicCustomizer_shouldSortPathsTagsAndSchemasConsistently() {
        OpenAPI api = new OpenAPI();
        Paths paths = new Paths();
        paths.addPathItem("/knows/turns/{turnId}", new PathItem());
        paths.addPathItem("/knows/auth/login/phone", new PathItem());
        paths.addPathItem("/knows/ai/usage/summary", new PathItem());
        api.setPaths(paths);
        api.setTags(List.of(new Tag().name("turns"), new Tag().name("auth"), new Tag().name("ai-usage")));

        Schema<Object> schema = new Schema<>();
        Map<String, Schema> props = new LinkedHashMap<>();
        props.put("zField", new Schema<>());
        props.put("aField", new Schema<>());
        schema.setProperties(props);
        Components components = new Components();
        Map<String, Schema> schemas = new LinkedHashMap<>();
        schemas.put("ZModel", schema);
        schemas.put("AModel", new Schema<>());
        components.setSchemas(schemas);
        api.setComponents(components);

        new OpenApiDeterministicCustomizer().customise(api);

        assertEquals(
                List.of("/knows/ai/usage/summary", "/knows/auth/login/phone", "/knows/turns/{turnId}"),
                new ArrayList<>(api.getPaths().keySet()));
        assertEquals(
                List.of("ai-usage", "auth", "turns"),
                api.getTags().stream().map(Tag::getName).toList());
        assertEquals(
                List.of("AModel", "ZModel"),
                new ArrayList<>(api.getComponents().getSchemas().keySet()));
        assertEquals(
                List.of("aField", "zField"),
                new ArrayList<>(api.getComponents().getSchemas().get("ZModel").getProperties().keySet()));
    }
}
