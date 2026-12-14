package com.gdutelc.service.impl;

import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import org.junit.jupiter.api.Test;

import static com.gdutelc.common.constant.UrlConstant.EHALL_URL;
import static org.junit.jupiter.api.Assertions.assertEquals;

class LoginRedirectTest {
    private String redirect(String location) {
        Response response = new Response.Builder()
                .request(new Request.Builder().url(EHALL_URL).build())
                .protocol(Protocol.HTTP_1_1).code(302).message("Found")
                .header("Location", location).build();
        return LoginServiceImpl.secureRedirect(response).header("Location");
    }

    @Test
    void upgradesIdentityProviderRedirectWithoutChangingQuery() {
        String path = "/personalInfo/index.html?next=%2Fportal%3Fa%3D1";
        assertEquals("https://authserver.gdut.edu.cn" + path, redirect("http://authserver.gdut.edu.cn" + path));
    }

    @Test
    void leavesOtherDestinationsToTheClientRedirectPolicy() {
        for (String location : new String[]{"/personalInfo/", "https://authserver.gdut.edu.cn/",
                "http://other.example/", "http://authserver.gdut.edu.cn:8080/"}) {
            assertEquals(location, redirect(location));
        }
    }
}
