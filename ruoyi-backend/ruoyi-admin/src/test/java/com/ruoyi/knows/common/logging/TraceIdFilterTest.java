package com.ruoyi.knows.common.logging;

import jakarta.servlet.ServletException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * L1 零库单测：TraceIdFilter 生成/复用/拒绝非法 X-Trace-Id，回写响应头并清理 MDC。
 */
class TraceIdFilterTest {

    private final TraceIdFilter filter = new TraceIdFilter();

    @AfterEach
    void clearMdc() {
        TraceIds.clear();
    }

    @Test
    void generatesTraceIdPropagatesMdcAndEchoesHeader() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/knows/chat/send");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<String> duringChain = new AtomicReference<>();

        filter.doFilter(request, response, (req, res) -> duringChain.set(TraceIds.current()));

        assertThat(duringChain.get()).matches("[0-9a-f]{32}");
        assertThat(response.getHeader(TraceIds.HEADER)).isEqualTo(duringChain.get());
        assertThat(TraceIds.current()).isNull();
    }

    @Test
    void reusesSafeIncomingTraceId() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/knows/chat/send");
        request.addHeader(TraceIds.HEADER, "  trace-abc_123.45  ");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<String> duringChain = new AtomicReference<>();

        filter.doFilter(request, response, (req, res) -> duringChain.set(TraceIds.current()));

        assertThat(duringChain.get()).isEqualTo("trace-abc_123.45");
        assertThat(response.getHeader(TraceIds.HEADER)).isEqualTo("trace-abc_123.45");
        assertThat(TraceIds.current()).isNull();
    }

    @Test
    void rejectsUnsafeIncomingTraceIdAndReplacesWithGeneratedOne() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/knows/session/list");
        request.addHeader(TraceIds.HEADER, "bad-trace\r\nX-Injected: 1");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<String> duringChain = new AtomicReference<>();

        filter.doFilter(request, response, (req, res) -> duringChain.set(TraceIds.current()));

        assertThat(duringChain.get()).matches("[0-9a-f]{32}");
        assertThat(response.getHeader(TraceIds.HEADER)).isEqualTo(duringChain.get());
        assertThat(response.getHeader(TraceIds.HEADER)).doesNotContain("Injected");
    }

    @Test
    void clearsMdcEvenWhenChainThrows() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/knows/error");
        MockHttpServletResponse response = new MockHttpServletResponse();

        assertThatThrownBy(() -> filter.doFilter(request, response, (req, res) -> {
            assertThat(TraceIds.current()).isNotBlank();
            throw new ServletException("boom");
        })).isInstanceOf(ServletException.class);

        assertThat(TraceIds.current()).isNull();
    }

    @Test
    void normalizeAcceptsSafeIdsAndRejectsOverlongOrIllegalValues() {
        assertThat(TraceIds.normalize("  abc-123_X.y  ")).isEqualTo("abc-123_X.y");
        assertThat(TraceIds.normalize(null)).isNull();
        assertThat(TraceIds.normalize("")).isNull();
        assertThat(TraceIds.normalize("has space")).isNull();
        assertThat(TraceIds.normalize("a".repeat(65))).isNull();
        assertThat(TraceIds.normalize("a".repeat(64))).hasSize(64);
    }
}
