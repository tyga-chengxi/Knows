package com.ruoyi.knows.auth;

/**
 * M3 微信小程序外部身份端口：服务端以 code 换取 openid/unionid 与手机号，严禁信任前端传入手机号。
 */
public interface WeChatAuthPort {

    WeChatSession code2Session(String code);

    String exchangePhoneNumber(String phoneCode);

    record WeChatSession(String appId, String openid, String unionid) {
    }
}
