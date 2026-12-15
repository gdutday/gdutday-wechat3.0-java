package com.gdutelc;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.module.paramnames.ParameterNamesModule;
import com.gdutelc.controller.wechat.GdutDaysV3Controller;
import com.gdutelc.domain.DTO.LoginDto;
import com.gdutelc.domain.GdutDayWechatUser;
import com.gdutelc.framework.exception.GlobalExceptionHandler;
import com.gdutelc.service.impl.ExamScoreServiceImpl;
import com.gdutelc.service.impl.GdutDayServiceImpl;
import com.gdutelc.service.impl.LoginServiceImpl;
import com.gdutelc.service.impl.ScheduleInfoServiceImpl;
import com.gdutelc.utils.LiUtils;
import com.gdutelc.utils.OkHttpUtils;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Response;
import okhttp3.ResponseBody;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mockStatic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class GraduateApiContractTest {
    private static final String QUERY = """
            {"cookies":"test=fixture;","userType":2}
            """;
    private static final String TERMS = """
            {"code":"0","datas":{"kfdxnxqcx":{"rows":[{"WID":"20261","SFDQXQ":1}]}}}
            """;
    private final ObjectMapper mapper = new ObjectMapper().registerModule(new ParameterNamesModule());
    private final Map<String, String> replies = new HashMap<>();
    private MockMvc mvc;

    @BeforeEach
    void setup() {
        var client = new OkHttpClient.Builder().addInterceptor(chain -> {
            var request = chain.request();
            assertEquals("test=fixture;", request.header("Cookie"));
            String path = request.url().encodedPath();
            String key = path.substring(path.lastIndexOf('/') + 1);
            if (key.equals("xspkjgcx.do")) {
                assertEquals("POST", request.method());
                key += ":" + request.url().queryParameter("XNXQDM");
            } else {
                assertEquals("GET", request.method());
            }
            String body = replies.get(key);
            assertNotNull(body, "Unexpected upstream request: " + key);
            String type = body.startsWith("<") ? "text/html" : "application/json";
            return new Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                    .body(ResponseBody.create(body, MediaType.get(type))).build();
        }).build();
        var utils = new OkHttpUtils();
        ReflectionTestUtils.setField(utils, "okHttpClient", client);
        var scores = new ExamScoreServiceImpl();
        var schedule = new ScheduleInfoServiceImpl();
        var days = new GdutDayServiceImpl();
        ReflectionTestUtils.setField(scores, "okHttpUtils", utils);
        ReflectionTestUtils.setField(schedule, "okHttpUtils", utils);
        ReflectionTestUtils.setField(days, "okHttpUtils", utils);
        ReflectionTestUtils.setField(days, "scheduleInfoService", schedule);
        var controller = new GdutDaysV3Controller();
        ReflectionTestUtils.setField(controller, "loginService", new LoginServiceImpl() {
            @Override
            public LoginDto gdutDayWechatUserLogin(GdutDayWechatUser user) {
                assertEquals("student", user.getUser());
                assertEquals("fixture", user.getPassword());
                assertEquals(2, user.getLoginType());
                assertEquals(2, user.getUserType());
                return new LoginDto("test=fixture;", 2);
            }
        });
        ReflectionTestUtils.setField(controller, "examScoreService", scores);
        ReflectionTestUtils.setField(controller, "scheduleInfoService", schedule);
        ReflectionTestUtils.setField(controller, "gdutDayService", days);
        mvc = MockMvcBuilders.standaloneSetup(controller).setControllerAdvice(new GlobalExceptionHandler())
                .setMessageConverters(new MappingJackson2HttpMessageConverter(mapper)).build();
    }

    private JsonNode request(String endpoint, String body) throws Exception {
        var response = mvc.perform(post("/gdutDay3/" + endpoint).contentType("application/json").content(body))
                .andExpect(status().isOk()).andReturn().getResponse();
        return mapper.readTree(response.getContentAsByteArray());
    }

    @Test
    void loginKeepsOriginalFieldNamesAndNumericRole() throws Exception {
        try (var crypto = mockStatic(LiUtils.class)) {
            crypto.when(() -> LiUtils.loginECBPkcs7PAddingDecrypt("encoded")).thenReturn("fixture");
            assertEquals(mapper.readTree("""
                    {"code":200,"msg":"操作成功","data":{"campus":"大学城校区","weCookies":"test=fixture;","userType":2}}
                    """), request("login", """
                    {"user":"student","password":"encoded","loginType":2,"userType":2}
                    """));
        }
    }

    @Test
    void termIsAStringEvenWhenOnlyWidIsAvailable() throws Exception {
        replies.put("kfdxnxqcx.do", TERMS);
        assertEquals(mapper.readTree("""
                {"code":200,"msg":"获取最新学期成功！","data":"20261"}
                """), request("getTerm", QUERY));
    }

    @Test
    void scoresKeepTermGroupsStringValuesNullFieldsAndMissingResultFilter() throws Exception {
        replies.put("xscjcx.do", """
                {"code":"0","datas":{"xscjcx":{"rows":[
                  {"KCMC":"算法","XF":2,"DYBFZCJ":85,"XNXQDM":"20221","KCLBMC":"必修"},
                  {"KCMC":"待录入","XF":1,"DYBFZCJ":null,"XNXQDM":"20221"},
                  {"KCMC":"统计","XF":1.5,"DYBFZCJ":70,"XNXQDM":"20222","KCLBMC":"选修"}
                ]}}}
                """);
        assertEquals(mapper.readTree("""
                {"code":200,"msg":"操作成功","data":{
                  "20221":[{"courseName":"算法","credit":"2","result":"85","term":"20221","type":"必修",
                            "gpa":"3.5","courseType":null,"option":null}],
                  "20222":[{"courseName":"统计","credit":"1.5","result":"70","term":"20222","type":"选修",
                            "gpa":"2.0","courseType":null,"option":null}]}}
                """), request("score", QUERY));
    }

    private ObjectNode emptySchedule() {
        ObjectNode result = mapper.createObjectNode().put("code", 200).put("msg", "操作成功");
        ObjectNode weeks = result.putObject("data");
        for (int week = 1; week <= 21; week++) {
            weeks.putArray(String.valueOf(week));
        }
        return result;
    }

    @Test
    void explicitTermKeepsWeekGroupsAndMergesConsecutiveSections() throws Exception {
        replies.put("xspkjgcx.do:20222", """
                {"code":0,"datas":{"xspkjgcx":{"rows":[
                  {"KCMC":"数学","JASMC":"教1（专用课室）","JSXM":"李老师","BJMC":"一班","XQ":3,"KSSJ":830,"JSSJ":915,"ZCMC":"1-2周"},
                  {"KCMC":"数学","JASMC":"教1（专用课室）","JSXM":"李老师","BJMC":"一班","XQ":3,"KSSJ":920,"JSSJ":1005,"ZCMC":"1-2周"}
                ]}}}
                """);
        ObjectNode expected = emptySchedule();
        for (String week : new String[]{"1", "2"}) {
            ((ObjectNode) expected.get("data")).putArray(week).addObject()
                    .put("courseName", "数学").put("coursePlace", "教1").put("courseTeacher", "李老师")
                    .put("courseWeek", week).put("courseDay", "3").put("courseSection", "1,2").put("courseDescription", "一班");
        }
        assertEquals(expected, request("schedule", """
                {"cookies":"test=fixture;","userType":2,"termId":20222}
                """));
    }

    @Test
    void absentTermAndEmptyResultsKeepAllWeeksAndEmptyScoreObject() throws Exception {
        replies.put("kfdxnxqcx.do", TERMS);
        replies.put("xspkjgcx.do:20261", "{\"code\":0,\"datas\":{\"xspkjgcx\":{\"rows\":[]}}}");
        replies.put("xscjcx.do", "{\"code\":0,\"datas\":{\"xscjcx\":{\"rows\":[]}}}");
        assertEquals(emptySchedule(), request("schedule", QUERY));
        assertEquals(mapper.readTree("{\"code\":200,\"msg\":\"操作成功\",\"data\":{}}"), request("score", QUERY));
    }

    @ParameterizedTest
    @ValueSource(strings = {"score", "getTerm", "schedule"})
    void expiredSessionHasExplicitCodeWithoutData(String endpoint) throws Exception {
        String loginPage = "<html><form id='pwdFromId'></form></html>";
        replies.put("kfdxnxqcx.do", loginPage);
        replies.put("xscjcx.do", loginPage);
        replies.put("xspkjgcx.do:20222", loginPage);
        assertEquals(mapper.readTree("""
                {"code":4007,"msg":"身份信息过期，请重新登录！"}
                """), request(endpoint, endpoint.equals("schedule") ? """
                {"cookies":"test=fixture;","userType":2,"termId":20222}
                """ : QUERY));
    }
}
