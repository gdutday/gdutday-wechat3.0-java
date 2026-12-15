package com.gdutelc.service.impl;

import com.gdutelc.domain.GdutDayWechatUser;
import com.gdutelc.framework.exception.ServiceException;
import com.gdutelc.service.adapter.AbstractLoginAdapter;
import com.gdutelc.utils.OkHttpUtils;
import okhttp3.Cookie;
import okhttp3.CookieJar;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static com.gdutelc.common.constant.UrlConstant.*;
import static org.junit.jupiter.api.Assertions.*;

class EhallLoginTest {
    private final LoginServiceImpl login = new LoginServiceImpl();
    private final GdutDayWechatUser user = new GdutDayWechatUser("fixture", "unused", null, 2, 2, null);
    private int posts;
    private int follows;
    private int identityChecks;
    private CookieJar loginJar;
    private int loginStatus = 302;
    private String destination = "http://authserver.gdut.edu.cn/continue";
    private int identityStatus = 200;
    private String identity = "{\"uid\":\"20001\"}";

    @BeforeEach
    void setup() {
        OkHttpUtils http = new OkHttpUtils() {
            @Override
            public OkHttpClient makeOkhttpClient(CookieJar jar) {
                loginJar = jar;
                return super.makeOkhttpClient(jar);
            }
        };
        OkHttpClient client = new OkHttpClient.Builder().addInterceptor(chain -> {
            Request request = chain.request();
            HttpUrl url = request.url();
            if (url.toString().equals(EHALL_URL)) {
                if (request.method().equals("GET")) {
                    return reply(request, 200, "<form id='pwdFromId'><input type='hidden' id='pwdEncryptSalt' value='0123456789abcdef'></form>");
                }
                posts++;
                return reply(request, loginStatus, "").newBuilder()
                        .header("Location", destination).build();
            }
            if (url.encodedPath().equals("/continue")) {
                assertEquals("https://authserver.gdut.edu.cn/continue", url.toString());
                assertEquals("GET", request.method());
                assertNull(request.body());
                assertTrue(++follows <= 5);
                return reply(request, 302, "").newBuilder().header("Location", "/continue").build();
            }
            if (url.toString().equals("http://ehall.gdut.edu.cn/new/index.html")) {
                follows++;
                return reply(request, 200, "<html>portal</html>");
            }
            if (url.toString().equals(EHALL_USER_INFO)) {
                identityChecks++;
                return reply(request, identityStatus, identity);
            }
            if (url.toString().equals(GRADUATE_EHALL_LOGIN)) {
                HttpUrl portal = HttpUrl.get(url.queryParameter("service"));
                loginJar.saveFromResponse(portal, List.of(Cookie.parse(portal, "GS_SESSIONID=fixture; Path=/gsapp/")));
                return reply(request.newBuilder().url(portal).build(), 200, "<html><script src='portal.js'></script></html>");
            }
            assertTrue(url.toString().equals(GRADUATE_EHALL_SCORE_LOGIN) || url.toString().equals(GRADUATE_KB_LOGIN));
            return reply(request, 200, "<html><script src='app.js'></script></html>");
        }).build();
        ReflectionTestUtils.setField(http, "okHttpClient", client);
        ReflectionTestUtils.setField(login, "okHttpUtils", http);
        ReflectionTestUtils.setField(login, AbstractLoginAdapter.class, "okHttpUtils", http, OkHttpUtils.class);
    }

    private Response reply(Request request, int code, String body) {
        return new Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code).message("fixture")
                .body(ResponseBody.create(body, MediaType.get("text/html"))).build();
    }

    @Test
    void repeatedRedirectsAllowVerifiedGraduateToFinishLogin() {
        var result = login.ehallLogin(user);
        assertEquals(2, result.getUserType());
        assertEquals("GS_SESSIONID=fixture;", result.getWeCookies());
        assertEquals(1, posts);
        assertEquals(5, follows);
        assertEquals(1, identityChecks);
    }

    @Test
    void repeatedRedirectsReachIdentityCheckWithoutResubmittingTheForm() {
        identity = "{}";
        assertThrows(ServiceException.class, () -> login.ehallLogin(user));
        assertEquals(1, posts);
        assertEquals(5, follows);
        assertEquals(1, identityChecks);
    }

    @Test
    void errorResponseWithUidCannotAuthorizeUser() {
        identityStatus = 403;
        assertThrows(ServiceException.class, () -> login.ehallLogin(user));
        assertEquals(1, identityChecks);
    }

    @ParameterizedTest
    @ValueSource(ints = {401, 403, 503})
    void upstreamErrorsStopBeforeIdentityCheck(int status) {
        loginStatus = status;
        assertThrows(ServiceException.class, () -> login.ehallLogin(user));
        assertEquals(1, posts);
        assertEquals(0, identityChecks);
    }

    @Test
    void httpRedirectToCampusSubdomainIsAccepted() {
        destination = "http://ehall.gdut.edu.cn/new/index.html";
        var result = login.ehallLogin(user);
        assertEquals(2, result.getUserType());
        assertEquals(1, posts);
        assertEquals(1, follows);
        assertEquals(1, identityChecks);
    }

    @ParameterizedTest
    @ValueSource(strings = {"http://other.example/", "https://untrusted.example/", "http://authserver.gdut.edu.cn:8080/"})
    void refusesUnsafeDestinations(String location) {
        destination = location;
        assertThrows(ServiceException.class, () -> login.ehallLogin(user));
        assertEquals(1, posts);
        assertEquals(0, identityChecks);
    }
}
