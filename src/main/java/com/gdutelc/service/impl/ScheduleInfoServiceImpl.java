package com.gdutelc.service.impl;

import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONException;
import com.alibaba.fastjson.JSONObject;
import com.gdutelc.common.constant.RoleConstant;
import com.gdutelc.common.constant.UrlConstant;
import com.gdutelc.domain.DTO.ScheduleInfoDto;
import com.gdutelc.domain.query.ScheduleInfoQueryDto;
import com.gdutelc.framework.common.HttpStatus;
import com.gdutelc.framework.exception.ServiceException;
import com.gdutelc.service.ScheduleInfoService;
import com.gdutelc.utils.JsoupUtils;
import com.gdutelc.utils.OkHttpUtils;
import com.gdutelc.utils.StringUtils;
import jakarta.annotation.Resource;
import okhttp3.OkHttpClient;
import okhttp3.Response;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.BeanUtils;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.util.*;
import java.util.stream.Collectors;

/**
 * @author Ymri
 * @version 1.0
 * @since 2024/1/28 23:45
 * ScheduleInfoServiceImpl 课表服务
 */
@Service
public class ScheduleInfoServiceImpl implements ScheduleInfoService {
    @Resource
    private OkHttpUtils okHttpUtils;
    private static final Logger LOG = LoggerFactory.getLogger("ScheduleInfoServiceImpl");
    private static final HashMap<Integer, Integer> timeToCourseSection;

    //
    static {
        timeToCourseSection = new HashMap<>();
        timeToCourseSection.put(830, 1);
        timeToCourseSection.put(915, 1);
        timeToCourseSection.put(920, 2);
        timeToCourseSection.put(1005, 2);
        timeToCourseSection.put(1025, 3);
        timeToCourseSection.put(1110, 3);
        timeToCourseSection.put(1115, 4);
        timeToCourseSection.put(1200, 4);
        timeToCourseSection.put(1350, 5);
        timeToCourseSection.put(1435, 5);
        timeToCourseSection.put(1440, 6);
        timeToCourseSection.put(1525, 6);
        timeToCourseSection.put(1530, 7);
        timeToCourseSection.put(1615, 7);
        timeToCourseSection.put(1630, 8);
        timeToCourseSection.put(1715, 8);
        timeToCourseSection.put(1720, 9);
        timeToCourseSection.put(1805, 9);
        timeToCourseSection.put(1830, 10);
        timeToCourseSection.put(1915, 10);
        timeToCourseSection.put(1920, 11);
        timeToCourseSection.put(2005, 11);
        timeToCourseSection.put(2010, 12);
        timeToCourseSection.put(2055, 12);
    }

    @Override
    public Map<String, ArrayList<ScheduleInfoDto>> getScheduleInfo(ScheduleInfoQueryDto queryDto) {
        OkHttpClient client = okHttpUtils.makeOkhttpClient();
        Integer termId = queryDto.getTermId();
        if (RoleConstant.UNDER_GRADUATE.equals(queryDto.getUserType())) {
            int term = termId == null ? 0 : (termId / 10) * 100 + termId % 10;
            return getUnderGraduateSchedule(client, term, queryDto.getCookies());
        }
        if (RoleConstant.GRADUATE.equals(queryDto.getUserType())) {
            int term = termId == null ? getGraduateTermId(queryDto.getCookies(), client) : termId;
            return getGraduateSchedule(client, term, queryDto.getCookies());
        }
        return null;
    }

    /**
     * 获取研究生课表
     *
     * @param okHttpClient 请求
     * @param termId       学期信息
     * @param cookies      cookie
     * @return Map
     */
    private Map<String, ArrayList<ScheduleInfoDto>> getGraduateSchedule(OkHttpClient okHttpClient, Integer termId, String cookies) {
        String url = UrlConstant.GRADUATE_KB;
        url = url.replace("20221", termId.toString());
        JSONArray rows;
        OkHttpClient client = okHttpClient.newBuilder().followRedirects(false).build();
        try (Response response = okHttpUtils.postByFormUrlWithCookie(client, url, JsoupUtils.map2PostUrlCodeString(new HashMap<>()), cookies)) {
            rows = GraduateResponse.rows(response, "xspkjgcx", HttpStatus.f006);
        } catch (IOException e) {
            throw new ServiceException("网络请求异常，请重试！", HttpStatus.f5001);
        }
        return mapGraduateSchedule(rows);
    }

    /**
     * 研究生课表数据清洗
     *
     * @param content 请求返回的数据
     * @return Map
     */
    public Map<String, ArrayList<ScheduleInfoDto>> getGraduateScheduleDataClear(String content) {
        return mapGraduateSchedule(GraduateResponse.parseRows(content, "xspkjgcx", HttpStatus.f006));
    }

    private Map<String, ArrayList<ScheduleInfoDto>> mapGraduateSchedule(JSONArray rows) {
        LinkedHashMap<String, ArrayList<ScheduleInfoDto>> map = new LinkedHashMap<>();
        for (int i = 1; i < 22; i++) {
            map.put(String.valueOf(i), new ArrayList<>());
        }
        try {
            for (int i = 0; i < rows.size(); i++) {
                JSONObject jsonObject1 = rows.getJSONObject(i);
                ScheduleInfoDto scheduleInfoDto = new ScheduleInfoDto();
                //课程名称
                scheduleInfoDto.setCourseName(jsonObject1.getString("KCMC"));
                //地点
                String classroom = "未安排教室";
                if (StringUtils.isNotEmpty(jsonObject1.getString("JASMC"))) {
                    classroom = jsonObject1.getString("JASMC").replace("(", "")
                            .replace(")", "").replace("专用课室", "")
                            .replace("（", "").replace("）", "").replace(" ", "");
                }
                scheduleInfoDto.setCoursePlace(classroom);
                String teacher = "未安排老师";
                if (StringUtils.isNotEmpty(jsonObject1.getString("JSXM"))) {
                    teacher = jsonObject1.getString("JSXM");
                }
                //老师
                scheduleInfoDto.setCourseTeacher(teacher);
                //星期
                scheduleInfoDto.setCourseDay(jsonObject1.getString("XQ"));
                // 课程描述
                String description = "暂无课程描述";
                if (StringUtils.isNotEmpty(jsonObject1.getString("BJMC"))) {
                    description = jsonObject1.getString("BJMC");
                }
                scheduleInfoDto.setCourseDescription(description);
                //节次
                Integer startTime = jsonObject1.getInteger("KSSJ");
                Integer endTime = jsonObject1.getInteger("JSSJ");
                // 根据开始时间获得结束时间
                Integer i1 = ScheduleInfoServiceImpl.timeToCourseSection.get(startTime);
                Integer i2 = ScheduleInfoServiceImpl.timeToCourseSection.get(endTime);
                if (i1 == null || i2 == null || i1 > i2) {
                    throw new ServiceException("研究生课表节次异常！", HttpStatus.f006);
                }
                //周次
                String zcmc = jsonObject1.getString("ZCMC");
                zcmc = zcmc.replaceAll(" ", "");
                String[] strings = zcmc.split(",");
                for (String string : strings) {
                    string = string.replace("周", "");
                    if (string.contains("-")) {
                        // 正常的 1-11周
                        String[] strings1 = string.split("-");
                        int startCd = Integer.parseInt(strings1[0]);
                        int endCd = -1;
                        // 0 表明
                        int oddsFlag = -1;
                        // 单双周特殊判断
                        if (strings1[1].contains("双")) {
                            oddsFlag = 0;
                            endCd = Integer.parseInt(strings1[1].replace("双", ""));
                        } else if (strings1[1].contains("单")) {
                            oddsFlag = 1;
                            endCd = Integer.parseInt(strings1[1].replace("单", ""));
                        } else {
                            endCd = Integer.parseInt(strings1[1]);
                        }

                        for (int j = startCd; j <= endCd; j++) {
                            // 跳过不符合要求的周次
                            if (oddsFlag >= 0 && !(j % 2 == oddsFlag)) {
                                continue;
                            }
                            addSections(map, String.valueOf(j), scheduleInfoDto, i1, i2);
                        }
                    } else {
                        // 只有单周情况
                        addSections(map, string, scheduleInfoDto, i1, i2);
                    }
                }
            }
        } catch (NumberFormatException e) {
            throw new ServiceException("数据处理异常，请检查身份是否过期！", HttpStatus.BAD_REQUEST);
        } catch (JSONException e) {
            throw new ServiceException("请检查输入参数或者身份是否过期！", HttpStatus.BAD_REQUEST);
        }
        //合并连续的课
        for (int i = 1; i < 22; i++) {
            ArrayList<ScheduleInfoDto> scheduleInfoDtos = map.get(i + "");
            Map<String, List<ScheduleInfoDto>> collect = scheduleInfoDtos.stream().collect(Collectors.groupingBy(scheduleInfoDto -> scheduleInfoDto.getCourseName() + scheduleInfoDto.getCoursePlace() + scheduleInfoDto.getCourseDay()));
            ArrayList<ScheduleInfoDto> scheduleInfoDtos1 = new ArrayList<>();
            collect.forEach((s, scheduleInfoDtos2) -> {
                scheduleInfoDtos2.sort(Comparator.comparingInt(a -> Integer.parseInt(a.getCourseSection())));
                Integer min = Integer.parseInt(scheduleInfoDtos2.get(0).getCourseSection());
                Integer max = Integer.parseInt(scheduleInfoDtos2.get(0).getCourseSection());
                for (int j = 1; j < scheduleInfoDtos2.size(); j++) {
                    Integer now = Integer.parseInt(scheduleInfoDtos2.get(j).getCourseSection());
                    if (now - max == 1) {
                        max = now;
                    } else {
                        ScheduleInfoDto scheduleInfoDto1 = new ScheduleInfoDto();
                        BeanUtils.copyProperties(scheduleInfoDtos2.get(j), scheduleInfoDto1);
                        String sc = min + "";
                        for (int k = min + 1; k <= max; k++) {
                            sc += ",";
                            sc += k;
                        }
                        scheduleInfoDto1.setCourseSection(sc);
                        scheduleInfoDtos1.add(scheduleInfoDto1);
                        min = now;
                        max = now;
                    }
                }
                ScheduleInfoDto scheduleInfoDto1 = new ScheduleInfoDto();
                BeanUtils.copyProperties(scheduleInfoDtos2.get(0), scheduleInfoDto1);
                String sc = min + "";
                for (int k = min + 1; k <= max; k++) {
                    sc += ",";
                    sc += k;
                }
                scheduleInfoDto1.setCourseSection(sc);
                scheduleInfoDtos1.add(scheduleInfoDto1);
            });
            map.put(i + "", scheduleInfoDtos1);
        }
        return map;
    }

    /**
     * 本科生获取课表
     *
     * @param okHttpClient client
     * @param termId       学期信息
     * @param cookies      cookie
     * @return Map
     */
    private Map<String, ArrayList<ScheduleInfoDto>> getUnderGraduateSchedule(OkHttpClient okHttpClient, Integer termId, String cookies) {
        //本科生
        HashMap<String, String> paramMap = new HashMap<>(10);
        paramMap.put("xnxqdm", termId + "");
        paramMap.put("zc", "");
        paramMap.put("page", "1");
        paramMap.put("rows", "300");
        paramMap.put("sort", "kxh");
        paramMap.put("order", "asc");
        String content;
        try (Response response = okHttpUtils.postByFormUrl(okHttpClient, UrlConstant.UNDER_CLAZZ,
                JsoupUtils.map2PostUrlCodeString(paramMap),
                "https://jxfw.gdut.edu.cn/", cookies)) {
            assert response.body() != null;
            content = response.body().string();
            if (response.code() != 200 || StringUtils.isEmpty(content)) {
                throw new ServiceException("请求课表异常，请重试！", HttpStatus.f006);
            }
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
        //返回数据结构（节选）
        //{
        //  "total": 175,
        //       "rows": [
        //        {
        //            "dgksdm": "2740423",
        //            "jxbmc": "电子信息类22(7),电子信息类22(8)",
        //            "pkrs": "90",
        //            "kcmc": "模拟电子技术",
        //            "teaxms": "潘晴",
        //            "xq": "3",
        //            "jcdm": "0102",
        //            "jxcdmc": "教3-307",
        //            "zc": "1",
        //            "kxh": "1",
        //            "jxhjmc": "理论教学",
        //            "flfzmc": "",
        //            "sknrjj": "毕业要求与课程目标；第1章导言；3.1半导体基础知识；3.2.1半导体二极管的几种常见结构",
        //            "pkrq": "2023-08-30",
        //            "rownum_": "1"
        //        }]
        //}
        //统一数据结构，转为与研究生相同的数据结构
        //"code": 4000,
        //    "data": {
        //        "1": [
        //            {
        //                  课程地点
        //                "ad": "教2-425",
        //                  课程名称
        //                "cn": "工程硕士英语",
        //课程老师
        //                "tn": "杨燕荣",
        //                  星期几
        //                "wd": 1,
        //                  周次
        //                "w": "1",
        //                  课程描述
        //                "cc": "工程硕士英语5",
        //                  节次
        //                "cs": "6,7",
        //
        //                "key": "工程硕士英语1-12周1",
        //                "xs": 12,
        //                "id": 2
        //            },
        JSONObject jsonObject;
        try {
            jsonObject = JSON.parseObject(content);
            JSONArray jsonArray = JSON.parseArray(jsonObject.getString("rows"));
            ArrayList<ScheduleInfoDto> scheduleInfoDtos = new ArrayList<>();
            for (int i = 0; i < jsonArray.size(); i++) {
                JSONObject clazz = jsonArray.getJSONObject(i);
                ScheduleInfoDto scheduleInfoDto = new ScheduleInfoDto();
                scheduleInfoDto.setCoursePlace(clazz.getString("jxcdmc"));
                scheduleInfoDto.setCourseName(clazz.getString("kcmc"));
                scheduleInfoDto.setCourseTeacher(clazz.getString("teaxms"));
                scheduleInfoDto.setCourseDay(clazz.getString("xq"));
                scheduleInfoDto.setCourseWeek(clazz.getString("zc"));
                scheduleInfoDto.setCourseDescription(clazz.getString("sknrjj"));
                String jcdm = clazz.getString("jcdm");
                char[] charArray = jcdm.toCharArray();
                String cs = "";
                for (int j = 0; j < charArray.length; j += 2) {
                    String str = charArray[j] + "";
                    str += charArray[j + 1];
                    cs += Integer.parseInt(str);
                    if (j < charArray.length - 2) {
                        cs += ",";
                    }
                }
                scheduleInfoDto.setCourseSection(cs);
                scheduleInfoDtos.add(scheduleInfoDto);
            }
            HashMap<String, ArrayList<ScheduleInfoDto>> ansMap = new HashMap<>();
            //假定最多21周
            for (int i = 1; i < 22; i++) {
                ansMap.put(String.valueOf(i), new ArrayList<>());
            }
            for (ScheduleInfoDto scheduleInfoDto : scheduleInfoDtos) {
                ansMap.get(String.valueOf(scheduleInfoDto.getCourseWeek())).add(scheduleInfoDto);
            }
            return ansMap;
        } catch (JSONException e) {
            throw new ServiceException("网络请求异常，请重试！", HttpStatus.f5001);
        }

    }

    /**
     * 本科生自动获取学期信息
     *
     * @param cookie cookie
     * @return 学期信息
     */
    public Integer getUnderGraduateTermId(String cookie) {
        return -1;
    }

    public Integer getGraduateTermId(String cookie, OkHttpClient okHttpClient) {
        OkHttpClient client = okHttpClient.newBuilder().followRedirects(false).build();
        try (Response response = okHttpUtils.getAddCookie(client, UrlConstant.GRADUATE_SEMESTER, cookie)) {
            JSONArray rows = GraduateResponse.rows(response, "kfdxnxqcx", HttpStatus.f006);
            for (Object row : rows) {
                if (row instanceof JSONObject term && "1".equals(term.getString("SFDQXQ"))) {
                    return termId(term);
                }
            }
            if (!rows.isEmpty() && rows.get(0) instanceof JSONObject first) {
                return termId(first);
            }
            throw new ServiceException("研究生系统暂无可用学期！", HttpStatus.f006);
        } catch (IOException e) {
            LOG.warn(e.getMessage());
            throw new ServiceException("网络请求异常，请重试！", HttpStatus.f5001);
        }
    }

    private void addSections(Map<String, ArrayList<ScheduleInfoDto>> weeks, String week,
                             ScheduleInfoDto course, int start, int end) {
        List<ScheduleInfoDto> classes = weeks.get(week);
        if (classes == null) {
            throw new ServiceException("研究生课表周次异常！", HttpStatus.f006);
        }
        for (int section = start; section <= end; section++) {
            ScheduleInfoDto item = new ScheduleInfoDto();
            BeanUtils.copyProperties(course, item);
            item.setCourseWeek(week);
            item.setCourseSection(String.valueOf(section));
            classes.add(item);
        }
    }

    private int termId(JSONObject term) {
        for (String field : List.of("XNXQDM", "WID")) {
            String value = term.getString(field);
            if (value != null && value.matches("[0-9]{5}")) {
                return Integer.parseInt(value);
            }
        }
        throw new ServiceException("研究生系统返回的学期代码异常！", HttpStatus.f006);
    }
}
