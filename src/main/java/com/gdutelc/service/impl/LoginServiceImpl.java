package com.gdutelc.service.impl;

import com.alibaba.fastjson.JSONObject;
import com.gdutelc.domain.DTO.LoginDto;
import com.gdutelc.domain.GdutDayWechatUser;
import com.gdutelc.framework.common.HttpStatus;
import com.gdutelc.framework.exception.ServiceException;
import com.gdutelc.service.adapter.AbstractLoginAdapter;
import com.gdutelc.utils.*;
import jakarta.annotation.Resource;
import okhttp3.*;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

import static com.gdutelc.common.constant.UrlConstant.*;

/**
 * @author Ymri
 * @version 1.0
 * @since 2023/9/29 01:47
 * LoginServiceImpl
 */
@Service
public class LoginServiceImpl extends AbstractLoginAdapter {

    private static final int MAX_LOGIN_REDIRECTS = 5;

    @Resource
    private OkHttpUtils okHttpUtils;

    @Override
    public LoginDto jxfwLogin(GdutDayWechatUser gdutDayWechatUser) {
        GdutDayCookieJar gdutDayCookieJar = new GdutDayCookieJar();
        OkHttpClient okHttpClient = okHttpUtils.makeOkhttpClient(gdutDayCookieJar);
        HashMap<String, String> map = new HashMap<>(6);
        map.put("account", gdutDayWechatUser.getUser());
        map.put("pwd", gdutDayWechatUser.getPassword());
        map.put("verifycode", gdutDayWechatUser.getCode());
        RequestBody requestBody = JsoupUtils.map2PostUrlCodeString(map);
        Request request = new Request.Builder()
                .header("Cookie", gdutDayWechatUser.getJSessionId())
                .post(requestBody)
                .url(JXFW_LOGIN)
                .build();
        try (Response response = okHttpClient.newCall(request).execute()) {
            assert response.body() != null;
            String bodyStr = response.body().string();
            JSONObject object = JSONObject.parseObject(bodyStr);
            if (response.code() != 200 || object.getInteger("code") != 0) {
                String message = object.getString("message");
//                throw new ServiceException(message.equals("连接已过期") ? "验证码过期" : message
//                        , HttpStatus.f011);
                if (message.equals("验证码不正确")) {
                    throw new ServiceException(message, HttpStatus.f011);
                } else {
                    throw new ServiceException("账号或密码错误", HttpStatus.f005);
                }
            }
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
        return new LoginDto(gdutDayWechatUser.getJSessionId(), gdutDayWechatUser.getUserType());
    }

    @Override
    public void preLogin(GdutDayWechatUser gdutDayWechatUser, OkHttpClient myokHttpClient) {
        String html;
        try (Response response = okHttpUtils.get(myokHttpClient, EHALL_URL)) {
            assert response.body() != null;
            html = response.body().string();
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
        if (!okHttpUtils.checkStatus(html)) {
            throw new ServiceException("登录异常，请重新登录", HttpStatus.f003);
        }

        Document doc = Jsoup.parse(html);
        String pwdEncryptSalt = null;
        Map<String, String> tempMap = new HashMap<>(10);
        // 查找元素，例如查找id为"pwdFromId"的元素
        Elements pwdFromIdElements = doc.select("#pwdFromId");
        // 遍历找到的元素
        for (Element pwdFromIdElement : pwdFromIdElements) {
            // 查找该元素下的所有类型为"hidden"的input元素
            Elements hiddenInputs = pwdFromIdElement.select("input[type=hidden]");
            // 遍历这些input元素并获取它们的属性值
            for (Element hiddenInput : hiddenInputs) {
                String name = hiddenInput.attr("name");
                String value = hiddenInput.attr("value");
                if (!name.isEmpty()) {
                    tempMap.put(name, value);
                }
                // 查找并保存盐值（"pwdEncryptSalt"）
                String id = hiddenInput.attr("id");
                if ("pwdEncryptSalt".equals(id)) {
                    pwdEncryptSalt = value;
                }
            }
        }
        tempMap.put("", pwdEncryptSalt);
        tempMap.put("rememberMe", "true");
        tempMap.put("captcha", "");
        tempMap.put("username", gdutDayWechatUser.getUser());
        tempMap.put("password", LiUtils.cbcEncrypt(gdutDayWechatUser.getPassword(), pwdEncryptSalt));
        RequestBody requestBody = JsoupUtils.map2PostUrlCodeString(tempMap);
        OkHttpClient loginClient = myokHttpClient.newBuilder().followRedirects(false).build();
        try {
            followLoginRedirects(loginClient, requestBody);
        } catch (ServiceException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new ServiceException("统一认证请求失败，请稍后重试！", HttpStatus.f5001);
        }
    }

    private void followLoginRedirects(OkHttpClient client, RequestBody form) {
        String url = EHALL_URL;
        for (int hop = 0; hop <= MAX_LOGIN_REDIRECTS; hop++) {
            try (Response response = hop == 0 ? okHttpUtils.postByFormUrl(client, url, form)
                    : okHttpUtils.get(client, url)) {
                if (response.isSuccessful()) {
                    return;
                }
                if (!response.isRedirect()) {
                    throw new ServiceException("统一认证跳转未完成，请重新登录！", HttpStatus.f003);
                }
                String location = secureRedirect(response).header("Location");
                if (hop == MAX_LOGIN_REDIRECTS || location == null || location.isBlank()) {
                    return;
                }
                HttpUrl target = response.request().url().resolve(location);
                if (target == null || (!"https".equals(target.scheme()) && !"http".equals(target.scheme()))
                        || target.port() != HttpUrl.defaultPort(target.scheme())
                        || (!"gdut.edu.cn".equals(target.host()) && !target.host().endsWith(".gdut.edu.cn"))) {
                    throw new ServiceException("统一认证跳转地址异常，请重新登录！", HttpStatus.f003);
                }
                url = target.toString();
            }
        }
    }

    @Override
    public void postLoginByUrl(String url, OkHttpClient okHttpClient) {
        try (Response response = okHttpUtils.postByFormUrl(okHttpClient, url, RequestBody.create(new byte[0]))) {
            if (GraduateResponse.isEntry(url)) {
                GraduateResponse.checkEntry(url, response);
            } else if (response.code() != 200) {
                throw new ServiceException("登录异常，请重新登录！", HttpStatus.f003);
            }
        } catch (ServiceException e) {
            throw e;
        } catch (Exception e) {
            throw new ServiceException("网络请求异常，请重试！", HttpStatus.f5001);
        }
    }

    static Response secureRedirect(Response response) {
        String location = response.header("Location");
        if (!response.isRedirect() || location == null) {
            return response;
        }
        HttpUrl target = response.request().url().resolve(location);
        if (target == null || target.isHttps() || target.port() != 80
                || !response.request().url().host().equals(target.host())
                || !target.host().equals(HttpUrl.get(EHALL_URL).host())) {
            return response;
        }
        HttpUrl secure = target.newBuilder().scheme("https").port(443).build();
        return response.newBuilder().header("Location", secure.toString()).build();
    }
}
