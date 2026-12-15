package com.gdutelc.service.impl;

import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONException;
import com.alibaba.fastjson.JSONObject;
import com.gdutelc.framework.common.HttpStatus;
import com.gdutelc.framework.exception.ServiceException;
import okhttp3.HttpUrl;
import okhttp3.Response;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;

import java.io.IOException;
import java.util.Map;

import static com.gdutelc.common.constant.UrlConstant.*;

final class GraduateResponse {
    private static final Map<String, HttpUrl> ENTRIES = Map.of(
            GRADUATE_EHALL_LOGIN, HttpUrl.get(HttpUrl.get(GRADUATE_EHALL_LOGIN).queryParameter("service")),
            GRADUATE_EHALL_SCORE_LOGIN, HttpUrl.get(GRADUATE_EHALL_SCORE_LOGIN),
            GRADUATE_KB_LOGIN, HttpUrl.get(GRADUATE_KB_LOGIN));

    private GraduateResponse() {}

    static boolean isEntry(String url) {
        return ENTRIES.containsKey(url);
    }

    static void checkEntry(String entry, Response response) throws IOException {
        HttpUrl expected = ENTRIES.get(entry);
        HttpUrl actual = response.request().url();
        boolean validSchemeAndPort = ("https".equals(actual.scheme()) || "http".equals(actual.scheme()))
                && actual.port() == HttpUrl.defaultPort(actual.scheme());
        if (response.code() != 200 || !validSchemeAndPort
                || !actual.host().equals(expected.host())
                || !actual.encodedPath().equals(expected.encodedPath()) || response.body() == null) {
            throw new ServiceException("研究生系统授权未完成，请重新登录！", HttpStatus.f003);
        }
        String html = response.body().string().strip();
        Document page = Jsoup.parse(html);
        if (!html.startsWith("<") || isLoginPage(page) || page.selectFirst("script[src]") == null
                || html.contains("Please enable JavaScript and refresh the page")
                || page.text().matches("(?is).*(maintenance|系统维护|服务维护|正在维护).*")) {
            throw new ServiceException("研究生系统授权未完成，请重新登录！", HttpStatus.f003);
        }
    }

    private static boolean isLoginPage(Document page) {
        return page.selectFirst("#pwdFromId, #casLoginForm, input[type=password]") != null;
    }

    private static boolean redirectsToLogin(Response response) {
        String location = response.header("Location");
        if (!response.isRedirect() || location == null) {
            return false;
        }
        HttpUrl target = response.request().url().resolve(location);
        HttpUrl login = HttpUrl.get(EHALL_URL);
        return target != null && login.host().equals(target.host()) && login.encodedPath().equals(target.encodedPath());
    }

    static JSONArray rows(Response response, String section, int errorCode) throws IOException {
        if (response.code() == 401 || response.code() == 403 || redirectsToLogin(response)
                || response.request().url().host().equals(HttpUrl.get(EHALL_URL).host())) {
            throw expired();
        }
        if (response.code() != 200 || response.body() == null) {
            throw new ServiceException("研究生系统请求失败，HTTP " + response.code(), errorCode);
        }
        return parseRows(response.body().string(), section, errorCode);
    }

    static JSONArray parseRows(String body, String section, int errorCode) {
        if (body != null && body.stripLeading().startsWith("<") && isLoginPage(Jsoup.parse(body))) {
            throw expired();
        }
        try {
            JSONObject result = JSONObject.parseObject(body);
            if (result != null && result.containsKey("code") && !"0".equals(result.getString("code"))) {
                throw new ServiceException("研究生系统查询失败，请稍后重试！", errorCode);
            }
            if (result != null && result.get("datas") instanceof JSONObject data
                    && data.get(section) instanceof JSONObject table && table.get("rows") instanceof JSONArray rows) {
                return rows;
            }
        } catch (JSONException invalidJson) {
            throw new ServiceException("研究生系统返回的不是有效数据，请稍后重试！", errorCode);
        }
        throw new ServiceException("研究生系统返回的数据结构异常，请稍后重试！", errorCode);
    }

    private static ServiceException expired() {
        return new ServiceException("身份信息过期，请重新登录！", HttpStatus.f007);
    }
}
