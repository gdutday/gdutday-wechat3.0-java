package com.gdutelc.utils;

import okhttp3.Cookie;
import okhttp3.CookieJar;
import okhttp3.HttpUrl;
import org.jetbrains.annotations.NotNull;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class GdutDayCookieJar implements CookieJar {
    private record CookieKey(String name, String domain, String path) {}

    private final Map<CookieKey, Cookie> cookies = new LinkedHashMap<>();

    @Override
    public synchronized void saveFromResponse(@NotNull HttpUrl url, @NotNull List<Cookie> received) {
        long now = System.currentTimeMillis();
        for (Cookie cookie : received) {
            CookieKey key = new CookieKey(cookie.name(), cookie.domain(), cookie.path());
            if (cookie.expiresAt() <= now) {
                cookies.remove(key);
            } else {
                cookies.put(key, cookie);
            }
        }
    }

    @NotNull
    @Override
    public synchronized List<Cookie> loadForRequest(@NotNull HttpUrl url) {
        long now = System.currentTimeMillis();
        cookies.values().removeIf(cookie -> cookie.expiresAt() <= now);
        return cookies.values().stream()
                .filter(cookie -> cookie.matches(url))
                .sorted(Comparator.comparingInt((Cookie cookie) -> cookie.path().length()).reversed())
                .toList();
    }
}
