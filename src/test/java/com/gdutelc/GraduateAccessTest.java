package com.gdutelc;

import com.gdutelc.domain.GdutDayWechatUser;
import com.gdutelc.domain.query.BaseRequestDto;
import com.gdutelc.domain.query.ScheduleInfoQueryDto;
import com.gdutelc.framework.common.HttpStatus;
import com.gdutelc.framework.exception.ServiceException;
import com.gdutelc.service.adapter.AbstractLoginAdapter;
import com.gdutelc.service.impl.ExamScoreServiceImpl;
import com.gdutelc.service.impl.LoginServiceImpl;
import com.gdutelc.service.impl.ScheduleInfoServiceImpl;
import com.gdutelc.utils.GdutDayCookieJar;
import com.gdutelc.utils.OkHttpUtils;
import okhttp3.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static com.gdutelc.common.constant.UrlConstant.*;
import static org.junit.jupiter.api.Assertions.*;

class GraduateAccessTest {
    private static final String LOGIN_PAGE = "<html><form id='pwdFromId'></form></html>";
    private final OkHttpUtils http = new OkHttpUtils();
    private final ExamScoreServiceImpl scores = new ExamScoreServiceImpl();
    private final ScheduleInfoServiceImpl schedule = new ScheduleInfoServiceImpl();
    private CookieJar loginJar;
    private final LoginServiceImpl login = new LoginServiceImpl() {
        @Override
        public void preLogin(GdutDayWechatUser user, OkHttpClient client) {
            HttpUrl auth = HttpUrl.get(EHALL_USER_INFO);
            loginJar = client.cookieJar();
            loginJar.saveFromResponse(auth, List.of(Cookie.parse(auth, "route=personal; Path=/personalInfo")));
        }
    };
    private final BaseRequestDto query = new BaseRequestDto("test=fixture", 2);

    private OkHttpClient client(Interceptor fixture) {
        OkHttpClient client = new OkHttpClient.Builder().addInterceptor(fixture).build();
        ReflectionTestUtils.setField(http, "okHttpClient", client);
        for (Object service : List.of(scores, schedule, login)) {
            ReflectionTestUtils.setField(service, "okHttpUtils", http);
        }
        ReflectionTestUtils.setField(login, AbstractLoginAdapter.class, "okHttpUtils", http, OkHttpUtils.class);
        return client;
    }

    private Response reply(Request request, String body) {
        String type = body.startsWith("<") ? "text/html" : "application/json";
        return new Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(ResponseBody.create(body, MediaType.get(type))).build();
    }

    @Test
    void separatesCookiesByHostAndPathAndHonorsDeletion() {
        GdutDayCookieJar jar = new GdutDayCookieJar();
        HttpUrl auth = HttpUrl.get(EHALL_USER_INFO);
        HttpUrl graduate = HttpUrl.get(GRADUATE_EXAM);
        Cookie personal = Cookie.parse(auth, "route=personal; Path=/personalInfo");
        Cookie root = Cookie.parse(graduate, "route=portal; Path=/");
        Cookie app = Cookie.parse(graduate, "route=app; Path=/gsapp/sys/wdcjapp");
        jar.saveFromResponse(auth, List.of(personal));
        jar.saveFromResponse(graduate, List.of(root, app));
        assertEquals(List.of(personal), jar.loadForRequest(auth));
        assertEquals(List.of(app, root), jar.loadForRequest(graduate));
        assertEquals(List.of(root), jar.loadForRequest(HttpUrl.get(GRADUATE_SEMESTER)));
        jar.saveFromResponse(graduate, List.of(Cookie.parse(graduate, "route=; Max-Age=0; Path=/gsapp/sys/wdcjapp")));
        assertEquals(List.of(root), jar.loadForRequest(graduate));
    }

    @Test
    void rejectsLoginPageEvenWithStatus200() {
        OkHttpClient client = client(chain -> reply(chain.request(), LOGIN_PAGE));
        for (String entry : List.of(GRADUATE_EHALL_LOGIN, GRADUATE_EHALL_SCORE_LOGIN, GRADUATE_KB_LOGIN)) {
            assertThrows(ServiceException.class, () -> login.postLoginByUrl(entry, client));
        }
    }

    @Test
    void rejectsHttpDowngradeOnGraduateEntry() {
        HttpUrl httpEntry = HttpUrl.get(GRADUATE_KB_LOGIN).newBuilder().scheme("http").port(80).build();
        OkHttpClient client = client(chain -> reply(
                chain.request().newBuilder().url(httpEntry).build(),
                "<html><script src='app.js'></script></html>"));
        assertThrows(ServiceException.class, () -> login.postLoginByUrl(GRADUATE_KB_LOGIN, client));
    }

    @Test
    void rejectsRedirectBackToIdentityProvider() {
        OkHttpClient client = client(chain -> reply(chain.request().newBuilder().url(EHALL_URL).build(), "<html>Sign in</html>"));
        assertThrows(ServiceException.class, () -> login.postLoginByUrl(GRADUATE_KB_LOGIN, client));
    }

    @Test
    void distinguishesExpiredLoginFromApplicationError() {
        client(chain -> reply(chain.request(), LOGIN_PAGE));
        assertEquals(HttpStatus.f007, assertThrows(ServiceException.class, () -> scores.getExamScore(query)).getCode());
        assertEquals(HttpStatus.f007, assertThrows(ServiceException.class,
                () -> schedule.getScheduleInfo(new ScheduleInfoQueryDto("test=fixture", 2, null))).getCode());
        client(chain -> reply(chain.request(), "{\"code\":\"1\",\"msg\":\"unavailable\"}"));
        assertEquals(HttpStatus.f008, assertThrows(ServiceException.class, () -> scores.getExamScore(query)).getCode());
        assertEquals(HttpStatus.f006, assertThrows(ServiceException.class,
                () -> schedule.getScheduleInfo(new ScheduleInfoQueryDto("test=fixture", 2, 20261))).getCode());
    }

    @ParameterizedTest
    @ValueSource(strings = {GRADUATE_EHALL_SCORE_LOGIN, GRADUATE_KB_LOGIN})
    void rejectsMaintenancePageAtCorrectAppUrl(String entry) {
        var client = client(chain -> reply(chain.request(), "<html>Maintenance</html>"));
        assertEquals(HttpStatus.f003, assertThrows(ServiceException.class,
                () -> login.postLoginByUrl(entry, client)).getCode());
    }

    @Test
    void redirectsOnlySignalExpiryForSignIn() {
        for (String location : List.of("/maintenance", EHALL_URL)) {
            client(chain -> reply(chain.request(), "").newBuilder().code(302).header("Location", location).build());
            boolean expired = location.equals(EHALL_URL);
            assertEquals(expired ? HttpStatus.f007 : HttpStatus.f008,
                    assertThrows(ServiceException.class, () -> scores.getExamScore(query)).getCode());
            assertEquals(expired ? HttpStatus.f007 : HttpStatus.f006, assertThrows(ServiceException.class,
                    () -> schedule.getScheduleInfo(new ScheduleInfoQueryDto("test=fixture", 2, null))).getCode());
        }
    }

    @Test
    void usesNumericWidWhenTermIsFormattedForDisplay() {
        var client = client(chain -> reply(chain.request(), """
                {"code":0,"datas":{"kfdxnxqcx":{"rows":[{"XNXQDM":"2026-1","WID":"20261","SFDQXQ":1}]}}}
                """));
        assertEquals(20261, schedule.getGraduateTermId("test=fixture", client));
    }

    @Test
    void keepsSingleRowSpanningTwoSectionsAndSeparateAfternoonCourse() {
        var weeks = schedule.getGraduateScheduleDataClear("""
                {"code":0,"datas":{"xspkjgcx":{"rows":[
                    {"KCMC":"Math","XQ":1,"KSSJ":1350,"JSSJ":1435,"ZCMC":"1周"},
                    {"KCMC":"Math","XQ":1,"KSSJ":830,"JSSJ":1005,"ZCMC":"1-2周"}]}}}
                """);
        assertEquals(2, weeks.get("1").size());
        assertEquals("1,2", weeks.get("1").get(0).getCourseSection());
        assertEquals("5", weeks.get("1").get(1).getCourseSection());
        assertEquals("1,2", weeks.get("2").get(0).getCourseSection());
    }

    @Test
    void validatesGraduateSessionAndQueriesBothApps() {
        var user = new GdutDayWechatUser("fixture", "unused", null, 2, 2, null);
        for (boolean hasSession : List.of(false, true)) {
            client(chain -> {
                Request request = chain.request();
                HttpUrl url = request.url();
                if (url.toString().equals(EHALL_USER_INFO)) {
                    return reply(request, "{\"uid\":\"20001\"}");
                }
                if (url.toString().equals(GRADUATE_EHALL_LOGIN)) {
                    HttpUrl portal = HttpUrl.get(url.queryParameter("service"));
                    loginJar.saveFromResponse(portal, List.of(Cookie.parse(portal, "route=portal; Path=/")));
                    if (hasSession) {
                        loginJar.saveFromResponse(portal, List.of(Cookie.parse(portal, "GS_SESSIONID=fixture; Path=/gsapp/")));
                    }
                    return reply(request.newBuilder().url(portal).build(), "<html><script src='portal.js'></script></html>");
                }
                if (url.encodedPath().endsWith("/index.do")) {
                    return reply(request, "<html><script src='app.js'></script></html>");
                }
                assertEquals("GS_SESSIONID=fixture;route=portal;", request.header("Cookie"));
                if (url.toString().equals(GRADUATE_EXAM)) {
                    return reply(request, "{\"code\":0,\"datas\":{\"xscjcx\":{\"rows\":[]}}}");
                }
                assertEquals("20222", url.queryParameter("XNXQDM"));
                return reply(request, """
                        {"code":0,"datas":{"xspkjgcx":{"rows":[{"KCMC":"sample","XQ":1,"KSSJ":830,"JSSJ":915,"ZCMC":"1-2周"}]}}}
                        """);
            });
            if (!hasSession) {
                assertThrows(ServiceException.class, () -> login.gdutDayWechatUserLogin(user));
                continue;
            }
            var result = login.gdutDayWechatUserLogin(user);
            assertEquals(2, result.getUserType());
            assertTrue(scores.getExamScore(new BaseRequestDto(result.getWeCookies(), 2)).isEmpty());
            var weeks = schedule.getScheduleInfo(new ScheduleInfoQueryDto(result.getWeCookies(), 2, 20222));
            assertEquals(1, weeks.get("2").size());
        }
    }

    @Test
    void treatsUnavailablePageAndMissingTableAsQueryFailures() {
        for (String body : List.of("<html>Maintenance</html>", "{\"code\":0,\"datas\":{}}", "")) {
            client(chain -> reply(chain.request(), body));
            assertEquals(HttpStatus.f008, assertThrows(ServiceException.class, () -> scores.getExamScore(query)).getCode());
        }
    }

    @Test
    void acceptsEmptyScheduleAndNormalScores() {
        client(chain -> {
            Request request = chain.request();
            if (request.url().toString().equals(GRADUATE_EXAM)) {
                return reply(request, """
                        {"code":"0","datas":{"xscjcx":{"rows":[{"KCMC":"test","XNXQDM":"20221","DYBFZCJ":75}]}}}
                        """);
            }
            if (request.url().toString().equals(GRADUATE_SEMESTER)) {
                return reply(request, """
                        {"code":"0","datas":{"kfdxnxqcx":{"rows":[{"WID":"20252","SFDQXQ":0},{"XNXQDM":"20261","SFDQXQ":1}]}}}
                        """);
            }
            assertEquals("20261", request.url().queryParameter("XNXQDM"));
            return reply(request, "{\"code\":0,\"datas\":{\"xspkjgcx\":{\"rows\":[]}}}");
        });
        assertEquals("75", scores.getExamScore(query).get("20221").get(0).getResult());
        var weeks = schedule.getScheduleInfo(new ScheduleInfoQueryDto("test=fixture", 2, null));
        assertEquals(21, weeks.size());
        assertTrue(weeks.values().stream().allMatch(List::isEmpty));
    }
}
