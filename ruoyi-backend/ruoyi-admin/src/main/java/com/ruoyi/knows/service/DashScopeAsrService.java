package com.ruoyi.knows.service;

import java.io.File;

/**
 * DashScope 一句话语音识别服务
 * 封装 dashscope-sdk-java Recognition.call(File) 文件级直调。
 *
 * @author ruoyi
 */
public interface DashScopeAsrService {

    /**
     * 识别 WAV 文件，返回转写文本。
     *
     * @param file 校验通过的 WAV 文件（16k/单声道/16bit）
     * @return 转写文本（trim 后）
     */
    String recognize(File file);

    /**
     * 识别 WAV 文件（携带会话ID），返回转写文本。
     *
     * @param file      校验通过的 WAV 文件（16k/单声道/16bit）
     * @param sessionId 会话ID（可空）
     * @return 转写文本（trim 后）
     */
    String recognize(File file, String sessionId);
}
