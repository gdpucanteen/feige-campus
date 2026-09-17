package com.feige.service.config;

import okhttp3.Cookie;
import okhttp3.CookieJar;
import okhttp3.HttpUrl;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 内存 CookieJar — 为每个教务系统登录会话独立维护 Cookie。
 *
 * 教务系统登录涉及 CAS/WebVPN 多次重定向，需要在「获取验证码」与「提交登录」
 * 两个请求之间保持同一会话的 Cookie（JSESSIONID 等），因此每个会话使用独立的 CookieJar。
 */
public class MemoryCookieJar implements CookieJar {

    private final List<Cookie> cookies = new CopyOnWriteArrayList<>();

    @Override
    public void saveFromResponse(HttpUrl url, List<Cookie> newCookies) {
        for (Cookie nc : newCookies) {
            // 同名 Cookie 覆盖（按 name+domain+path 去重）
            cookies.removeIf(c -> c.name().equals(nc.name())
                    && c.domain().equals(nc.domain())
                    && c.path().equals(nc.path()));
            cookies.add(nc);
        }
    }

    @Override
    public List<Cookie> loadForRequest(HttpUrl url) {
        List<Cookie> matched = new ArrayList<>();
        for (Cookie c : cookies) {
            if (c.matches(url)) {
                matched.add(c);
            }
        }
        return matched;
    }
}
