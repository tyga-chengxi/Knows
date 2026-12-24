package com.ruoyi.knows.service.impl;

import cn.hutool.json.JSONArray;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.alibaba.dashscope.audio.asr.recognition.Recognition;
import com.alibaba.dashscope.audio.asr.recognition.RecognitionParam;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.knows.service.DashScopeAsrService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.File;

/**
 * DashScope 一句话语音识别实现
 * 基于 dashscope-sdk-java Recognition.call(File) 文件级一次识别（同步）。
 * 底层为 WebSocket 全双工实时识别（paraformer-realtime-v2），SDK 内部按
 * 16KB 分块模拟实时流发送，阻塞等待全部结果后返回完整 JSON。
 *
 * 规则（架构定稿）：
 *   - SDK 客户端单例初始化，api-key 从配置注入（环境变量），禁止硬编码
 *   - 返回文本 trim；空文本抛"识别结果为空"异常（走 500 降级）
 *   - 异常统一抛 ServiceException（message 不裸奔堆栈）
 *
 * @author ruoyi
 */
@Service
public class DashScopeAsrServiceImpl implements DashScopeAsrService {

    private static final Logger log = LoggerFactory.getLogger(DashScopeAsrServiceImpl.class);

    /** 一句话ASR模型 */
    private static final String ASR_MODEL = "paraformer-realtime-v2";
    /** 音频格式 WAV */
    private static final String AUDIO_FORMAT = "wav";
    /** 采样率 16k */
    private static final int SAMPLE_RATE = 16000;

    /** 从配置注入 api-key（application-dashscope.yml → 环境变量），禁止硬编码 */
    @Value("${spring.ai.dashscope.api-key:}")
    private String apiKey;

    /** SDK 客户端单例（内部持有 WebSocket 全双工连接池） */
    private final Recognition recognition = new Recognition();

    @Override
    public String recognize(File file) {
        return recognize(file, null);
    }

    @Override
    public String recognize(File file, String sessionId) {
        if (file == null || !file.exists()) {
            throw new ServiceException("音频文件不存在");
        }
        try {
            // 构建识别参数：模型/格式/采样率/apiKey
            RecognitionParam param = RecognitionParam.builder()
                    .model(ASR_MODEL)
                    .format(AUDIO_FORMAT)
                    .sampleRate(SAMPLE_RATE)
                    .apiKey(apiKey)
                    .build();

            // 文件级一次识别（同步阻塞返回 JSON：{"sentences":[...]})
            String resultJson = recognition.call(param, file);
            if (resultJson == null || resultJson.isEmpty()) {
                throw new ServiceException("识别结果为空");
            }

            // 解析 sentences 数组，拼接各句 text
            String text = parseText(resultJson);
            if (text == null || text.trim().isEmpty()) {
                throw new ServiceException("识别结果为空");
            }
            if (sessionId != null) {
                log.info("ASR recognize success, sessionId={}, textLen={}", sessionId, text.length());
            }
            return text.trim();
        } catch (ServiceException e) {
            throw e;
        } catch (Exception e) {
            log.error("ASR recognize failed, sessionId={}, err={}", sessionId, e.getMessage(), e);
            throw new ServiceException("语音识别失败，请重试或改用文字");
        }
    }

    /** 解析 Recognition.call 返回的 sentences JSON，拼接文本 */
    private String parseText(String json) {
        JSONObject root = JSONUtil.parseObj(json);
        JSONArray sentences = root.getJSONArray("sentences");
        if (sentences == null || sentences.isEmpty()) {
            return null;
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < sentences.size(); i++) {
            JSONObject s = sentences.getJSONObject(i);
            String text = s.getStr("text");
            if (text != null && !text.isEmpty()) {
                sb.append(text);
            }
        }
        return sb.toString();
    }
}
