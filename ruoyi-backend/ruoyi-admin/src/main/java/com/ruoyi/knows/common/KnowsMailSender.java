package com.ruoyi.knows.common;

import com.ruoyi.common.utils.StringUtils;
import com.ruoyi.knows.common.logging.LogMasker;
import jakarta.mail.internet.MimeMessage;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Component;

/**
 * 业务邮件发送薄封装（周报复盘 / 投递跟进提醒等程序化邮件）
 *
 * 写法参照 soul_chat 的 SoulMailSender：注入 JavaMailSender（由 spring.mail.* 自动装配）、
 * 发件人取 spring.mail.username、MimeMessageHelper(UTF-8)、异常向上抛由调用方决定重试。
 * 额外提供两点：
 *   1) {@link #isConfigured()}：未配置发件账号即视为通道不可用，调用方跳过发送并记录状态，
 *      **不抛异常、不阻断任务** —— 邮件是旁路能力，本地无凭证时也要能跑通与演示；
 *   2) {@link #sendHtml}：周报/提醒用内联样式 HTML 呈现，纯文本方法保留作降级。
 *
 * @author taixinyuan
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class KnowsMailSender {

    private final JavaMailSender javaMailSender;

    /** 发件人地址（Spring Boot Mail 约定：即 spring.mail.username） */
    @Value("${spring.mail.username:}")
    private String sendFrom;

    /** 邮件通道是否可用（未配 MAIL_USERNAME 时为 false） */
    public boolean isConfigured() {
        return StringUtils.isNotBlank(sendFrom);
    }

    /** 发件人地址（供调用方拼"回信地址/署名"） */
    public String from() {
        return sendFrom;
    }

    /** 发送纯文本邮件 */
    public void sendText(String to, String subject, String text) throws Exception {
        MimeMessage message = javaMailSender.createMimeMessage();
        MimeMessageHelper helper = new MimeMessageHelper(message, true, "UTF-8");
        helper.setFrom(sendFrom);
        helper.setTo(to);
        helper.setSubject(subject);
        helper.setText(text);
        javaMailSender.send(message);
        log.info("[业务邮件] 纯文本发送成功,to={},subject={}", LogMasker.maskEmail(to), subject);
    }

    /** 发送 HTML 邮件（邮件客户端要求内联样式，故 HTML 由调用方拼好传入） */
    public void sendHtml(String to, String subject, String html) throws Exception {
        MimeMessage message = javaMailSender.createMimeMessage();
        MimeMessageHelper helper = new MimeMessageHelper(message, true, "UTF-8");
        helper.setFrom(sendFrom);
        helper.setTo(to);
        helper.setSubject(subject);
        helper.setText(html, true);
        javaMailSender.send(message);
        log.info("[业务邮件] HTML发送成功,to={},subject={}", LogMasker.maskEmail(to), subject);
    }
}
