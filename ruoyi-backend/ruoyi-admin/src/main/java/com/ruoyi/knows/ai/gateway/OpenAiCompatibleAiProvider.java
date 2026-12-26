package com.ruoyi.knows.ai.gateway;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import com.ruoyi.knows.config.KnowsAiGatewayConfig;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.MessageType;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.scheduler.Schedulers;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * OpenAI 兼容协议备用供应商适配器（可对接 DeepSeek / OpenAI 兼容端点）。
 *
 * <p>未配置 {@code fallbackBaseUrl} 或 {@code fallbackApiKey} 时 {@link #isAvailable(String)}
 * 返回 {@code false}，不影响系统启动与单供应商运行。</p>
 */
@Component
public class OpenAiCompatibleAiProvider implements AiProviderAdapter {

    public static final String PROVIDER = "openai-compat";

    private final KnowsAiGatewayConfig config;

    public OpenAiCompatibleAiProvider(KnowsAiGatewayConfig config) {
        this.config = config;
    }

    @Override
    public String providerName() {
        KnowsAiGatewayConfig.Gateway gw = config == null ? null : config.getGateway();
        if (gw != null && gw.getFallbackProvider() != null && !gw.getFallbackProvider().isBlank()) {
            return gw.getFallbackProvider().trim();
        }
        return PROVIDER;
    }

    @Override
    public boolean isAvailable(String capability) {
        KnowsAiGatewayConfig.Gateway gw = config == null ? null : config.getGateway();
        if (gw == null || !gw.isFallbackEnabled()) {
            return false;
        }
        if (AiRerankRequest.CAP_RERANK.equalsIgnoreCase(capability)
                || AiEmbedRequest.CAP_EMBED.equalsIgnoreCase(capability)) {
            return false;
        }
        return hasRealConfig(gw.getFallbackBaseUrl()) && hasRealConfig(gw.getFallbackApiKey());
    }

    @Override
    public String defaultModel(String capability) {
        KnowsAiGatewayConfig.Gateway gw = config == null ? null : config.getGateway();
        if (gw != null && gw.getFallbackModel() != null && !gw.getFallbackModel().isBlank()) {
            return gw.getFallbackModel().trim();
        }
        return "deepseek-chat";
    }

    @Override
    public Flux<AiStreamChunk> chatStream(AiChatRequest request, String model, int attemptNo) {
        String effectiveModel = model == null || model.isBlank() ? defaultModel(request.capability()) : model;
        return Flux.<AiStreamChunk>create(sink -> {
            KnowsAiGatewayConfig.Gateway gw = config.getGateway();
            HttpClient client = HttpClient.newBuilder()
                    .connectTimeout(Duration.ofMillis(Math.max(1000, gw.getConnectTimeoutMs())))
                    .build();
            HttpRequest httpReq = buildChatRequest(gw, request, effectiveModel, true);
            try {
                HttpResponse<java.io.InputStream> resp = client.send(httpReq, HttpResponse.BodyHandlers.ofInputStream());
                if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
                    sink.error(new AiGatewayException(AiGatewayException.CODE_UPSTREAM_ERROR,
                            "备用模型 HTTP " + resp.statusCode(), true, resp.statusCode()));
                    return;
                }
                try (BufferedReader reader = new BufferedReader(
                        new InputStreamReader(resp.body(), StandardCharsets.UTF_8))) {
                    String line;
                    while (!sink.isCancelled() && (line = reader.readLine()) != null) {
                        if (!line.startsWith("data:")) {
                            continue;
                        }
                        String data = line.substring(5).trim();
                        if (data.isEmpty() || "[DONE]".equals(data)) {
                            break;
                        }
                        AiStreamChunk chunk = parseStreamLine(data, effectiveModel, attemptNo);
                        if (chunk != null) {
                            sink.next(chunk);
                        }
                    }
                }
                if (!sink.isCancelled()) {
                    sink.complete();
                }
            } catch (Exception e) {
                if (!sink.isCancelled()) {
                    sink.error(new AiGatewayException(AiGatewayException.CODE_UPSTREAM_ERROR,
                            "备用模型流式调用失败: " + e.getMessage(), true, 502, e));
                }
            }
        }).subscribeOn(Schedulers.boundedElastic());
    }

    @Override
    public AiChatResult chat(AiChatRequest request, String model, int attemptNo) {
        KnowsAiGatewayConfig.Gateway gw = config.getGateway();
        String effectiveModel = model == null || model.isBlank() ? defaultModel(request.capability()) : model;
        long start = System.currentTimeMillis();
        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(Math.max(1000, gw.getConnectTimeoutMs())))
                .build();
        try {
            HttpRequest httpReq = buildChatRequest(gw, request, effectiveModel, false);
            HttpResponse<String> resp = client.send(httpReq, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
                throw new AiGatewayException(AiGatewayException.CODE_UPSTREAM_ERROR,
                        "备用模型 HTTP " + resp.statusCode(), true, resp.statusCode());
            }
            JSONObject root = JSON.parseObject(resp.body());
            String content = extractSyncContent(root);
            AiUsage usage = extractUsage(root);
            if (usage == null) {
                usage = AiUsage.estimated(TokenEstimator.estimatePrompt(request.prompt()),
                        TokenEstimator.estimateText(content));
            }
            return new AiChatResult(content, usage, providerName(), effectiveModel, attemptNo,
                    System.currentTimeMillis() - start);
        } catch (AiGatewayException e) {
            throw e;
        } catch (Exception e) {
            throw new AiGatewayException(AiGatewayException.CODE_UPSTREAM_ERROR,
                    "备用模型同步调用失败: " + e.getMessage(), true, 502, e);
        }
    }

    private HttpRequest buildChatRequest(KnowsAiGatewayConfig.Gateway gw, AiChatRequest request,
                                         String model, boolean stream) {
        String base = gw.getFallbackBaseUrl().trim();
        String url = base.endsWith("/") ? base + "chat/completions" : base + "/chat/completions";
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", model);
        body.put("stream", stream);
        if (stream) {
            body.put("stream_options", Map.of("include_usage", true));
        }
        if (request.maxTokens() != null && request.maxTokens() > 0) {
            body.put("max_tokens", request.maxTokens());
        }
        body.put("messages", toOpenAiMessages(request.prompt()));
        return HttpRequest.newBuilder()
                .uri(URI.create(url))
                .timeout(Duration.ofMillis(Math.max(3000, gw.getReadTimeoutMs())))
                .header("Authorization", "Bearer " + gw.getFallbackApiKey().trim())
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(JSON.toJSONString(body), StandardCharsets.UTF_8))
                .build();
    }

    private static List<Map<String, String>> toOpenAiMessages(Prompt prompt) {
        List<Map<String, String>> list = new ArrayList<>();
        for (Message msg : prompt.getInstructions()) {
            if (msg == null) {
                continue;
            }
            String role = "user";
            if (msg.getMessageType() == MessageType.SYSTEM) {
                role = "system";
            } else if (msg.getMessageType() == MessageType.ASSISTANT) {
                role = "assistant";
            }
            list.add(Map.of("role", role, "content", msg.getText() == null ? "" : msg.getText()));
        }
        return list;
    }

    private AiStreamChunk parseStreamLine(String json, String model, int attemptNo) {
        JSONObject root = JSON.parseObject(json);
        if (root == null) {
            return null;
        }
        AiUsage usage = extractUsage(root);
        String text = "";
        JSONArray choices = root.getJSONArray("choices");
        if (choices != null && !choices.isEmpty()) {
            JSONObject delta = choices.getJSONObject(0).getJSONObject("delta");
            if (delta != null && delta.getString("content") != null) {
                text = delta.getString("content");
            }
        }
        if (text.isEmpty() && usage == null) {
            return null;
        }
        return new AiStreamChunk(text, usage, providerName(), model, attemptNo, false);
    }

    private static String extractSyncContent(JSONObject root) {
        if (root == null) {
            return "";
        }
        JSONArray choices = root.getJSONArray("choices");
        if (choices == null || choices.isEmpty()) {
            return "";
        }
        JSONObject msg = choices.getJSONObject(0).getJSONObject("message");
        return msg == null || msg.getString("content") == null ? "" : msg.getString("content");
    }

    private static AiUsage extractUsage(JSONObject root) {
        if (root == null || root.getJSONObject("usage") == null) {
            return null;
        }
        JSONObject u = root.getJSONObject("usage");
        int prompt = u.getIntValue("prompt_tokens");
        int completion = u.getIntValue("completion_tokens");
        int total = u.getIntValue("total_tokens");
        if (prompt == 0 && completion == 0 && total == 0) {
            return null;
        }
        return AiUsage.actual(prompt, completion, total);
    }

    private static boolean hasRealConfig(String val) {
        if (val == null || val.isBlank()) {
            return false;
        }
        String trimmed = val.trim();
        return !trimmed.contains("__CHANGE_ME__");
    }
}
