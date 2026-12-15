package com.gdutelc.service.adapter;

import com.alibaba.fastjson.JSONObject;
import com.gdutelc.domain.DTO.LoginDto;
import com.gdutelc.domain.GdutDayWechatUser;
import com.gdutelc.framework.common.HttpStatus;
import com.gdutelc.framework.exception.ServiceException;
import com.gdutelc.service.LoginService;
import com.gdutelc.utils.*;
import jakarta.annotation.Resource;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.extern.slf4j.Slf4j;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.RequestBody;
import okhttp3.Response;

import java.io.IOException;
import java.util.HashMap;

import static com.gdutelc.common.constant.LoginConstant.EHALL_LOGIN;
import static com.gdutelc.common.constant.LoginConstant.JXFW_LOGIN;
import static com.gdutelc.common.constant.RoleConstant.*;
import static com.gdutelc.common.constant.UrlConstant.*;

/**
 * @author Ymri
 * @version 1.0
 * @since 2023/9/29 01:03
 * AbstractLoginAdapter
 */
@Slf4j
public abstract class AbstractLoginAdapter implements LoginService {

    @Resource
    private OkHttpUtils okHttpUtils;

    @Override
    public LoginDto gdutDayWechatUserLogin(@NotNull GdutDayWechatUser gdutDayWechatUser) {
        switch (gdutDayWechatUser.getLoginType()) {
            case JXFW_LOGIN -> {
                // 只有本科才能使用教务系统直接登录
                if (!UNDER_GRADUATE.equals(gdutDayWechatUser.getUserType())) {
                    throw new ServiceException("登录类型错误！",HttpStatus.f003);
                }
                return jxfwLogin(gdutDayWechatUser);
            }
            case EHALL_LOGIN -> {
                return this.ehallLogin(gdutDayWechatUser);
            }
        }
        return null;
    }

    public String loginDecrypt(@NotBlank String loginInfo) {
        String loginInfoStr;
        try {
            loginInfoStr = LiUtils.decrypt(loginInfo);
        } catch (Exception e) {
            throw new ServiceException("Internal server error!", HttpStatus.ERROR);
        }
        return loginInfoStr;
    }

    /**
     * 本科教务管理
     *
     * @param gdutDayWechatUser 小程序登录VO
     */
    public abstract LoginDto jxfwLogin(GdutDayWechatUser gdutDayWechatUser);

    /**
     * check block
     *
     * @param user user
     */
    public boolean checkBlock(String user) {
        if (StringUtils.isEmpty(user)) {
            throw new ServiceException("请检查请求参数！", HttpStatus.f002);
        }
        OkHttpClient myokHttpClient = okHttpUtils.makeOkhttpClient();
        HashMap<String, String> map = new HashMap<>(3);
        map.put("username", user);
        map.put("_", Long.toString(System.currentTimeMillis()));
        RequestBody requestBody1 = JsoupUtils.map2PostUrlCodeString(map);
        //检查是否需要滑块认证
        try (Response response1 = okHttpUtils.postByFormUrl(myokHttpClient, CHECK_BLOCK_URL, requestBody1)) {
            JSONObject object;
            if (response1.code() != 200 || response1.body() == null) {
                log.error("统一认证滑块链接请求异常");
                throw new ServiceException("网络请求异常，请重试！", HttpStatus.f5001);
            }
            object = JSONObject.parseObject(response1.body().string());
            boolean isNeed = (boolean) object.get("isNeed");
            if (isNeed) {
                // 需要手动过滑块
                return true;
            } else {
                return false;
            }
        } catch (IOException e) {
            throw new ServiceException("网络请求异常，请重试！", HttpStatus.f5001);
        }
    }

    public LoginDto ehallLogin(GdutDayWechatUser user) {
        GdutDayCookieJar cookieJar = new GdutDayCookieJar();
        OkHttpClient client = okHttpUtils.makeOkhttpClient(cookieJar);
        preLogin(user, client);
        int userType;
        try {
            userType = getUserInfoFromEhall(client);
        } catch (IOException failure) {
            throw new ServiceException("网络请求异常，请重试！", HttpStatus.f5001);
        }

        String dataUrl;
        if (userType == GRADUATE) {
            OkHttpClient graduateClient = okHttpUtils.makeOkhttpClientAuto(cookieJar);
            postLoginByUrl(GRADUATE_EHALL_LOGIN, graduateClient);
            postLoginByUrl(GRADUATE_EHALL_SCORE_LOGIN, graduateClient);
            postLoginByUrl(GRADUATE_KB_LOGIN, graduateClient);
            return new LoginDto(graduateCookies(cookieJar), userType);
        } else if (userType == UNDER_GRADUATE) {
            postLoginByUrl(UNDER_GRADUATE_LOGIN, okHttpUtils.makeOkhttpClientAuto(cookieJar));
            dataUrl = UNDER_CLAZZ;
        } else if (userType == TEACHER) {
            postLoginByUrl(TEACHER__EHALL_LOGIN, client);
            dataUrl = EHALL_USER_INFO;
        } else {
            throw new ServiceException("请检查请求参数！", HttpStatus.f002);
        }
        return new LoginDto(OkHttpUtils.getCookies(cookieJar.loadForRequest(HttpUrl.get(dataUrl))), userType);
    }

    private String graduateCookies(GdutDayCookieJar cookieJar) {
        HttpUrl scoreUrl = HttpUrl.get(GRADUATE_EXAM);
        var cookies = cookieJar.loadForRequest(HttpUrl.get(GRADUATE_SEMESTER)).stream()
                .filter(cookie -> cookie.matches(scoreUrl))
                .toList();
        if (cookies.stream().noneMatch(cookie -> "GS_SESSIONID".equals(cookie.name()) && !cookie.value().isBlank())) {
            throw new ServiceException("研究生系统未建立有效会话，请重新登录！", HttpStatus.f003);
        }
        return OkHttpUtils.getCookies(cookies);
    }

    /**
     * Pre login to ehall
     *
     * @param gdutDayWechatUser userInfo
     */
    public abstract void preLogin(GdutDayWechatUser gdutDayWechatUser, OkHttpClient myokHttpClient);


    /**
     * 从ehhall的接口获得用户类型，兼容三端
     *
     * @param myokHttpClient okhtpClient
     * @return 用户类型
     */
    public Integer getUserInfoFromEhall(OkHttpClient myokHttpClient) throws IOException {
        String html;
        String userNum;
        // 从接口获得用户类型
        try (Response response = okHttpUtils.get(myokHttpClient, EHALL_USER_INFO)) {
            if (!response.isSuccessful()) {
                throw new ServiceException("统一认证身份校验失败，请重新登录！", HttpStatus.f003);
            }
            assert response.body() != null;
            html = response.body().string();
        }
        userNum = OkHttpUtils.getUid(html);
        if (userNum == null) {
            throw new ServiceException("账号或密码错误！", HttpStatus.f005);
        }
        // 获得用户第一位编号
        int userType = Integer.parseInt(userNum.substring(0, 1));
        switch (userType) {
            case 3 -> {
                // 本科生
                return UNDER_GRADUATE;
            }
            case 2 -> {
                // 研究生
                return GRADUATE;
            }
            case 0 -> {
                // 老师
                return TEACHER;
            }
        }
        return -1;

    }

    /**
     * Login in to another system, just send a post request to OSS
     *
     * @param url          url
     * @param okHttpClient okHttpClient
     */
    public abstract void postLoginByUrl(String url, OkHttpClient okHttpClient);

}
