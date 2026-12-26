package cn.linkvideo.downloader;

import android.content.Context;
import android.webkit.CookieManager;
import android.webkit.WebSettings;
import android.webkit.WebStorage;

import java.io.IOException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class XWebSession {
    static final String LOGIN_URL = "https://x.com/i/flow/login";
    private static final Pattern AUTH_TOKEN_PAIR = Pattern.compile(
            "(?:^|[;\\s,&\"'])auth_token\\s*[=:]\\s*\"?([A-Za-z0-9_%-]{16,256})\"?");
    private static final Pattern CT0_PAIR = Pattern.compile(
            "(?:^|[;\\s,&\"'])ct0\\s*[=:]\\s*\"?([A-Za-z0-9_%-]{16,256})\"?");
    private static final Pattern BARE_TOKEN = Pattern.compile("^[A-Za-z0-9_%-]{16,256}$");

    static boolean loggedIn() {
        try {
            CookieManager cookies = CookieManager.getInstance();
            return hasAuthToken(cookies.getCookie("https://x.com"))
                    || hasAuthToken(cookies.getCookie("https://twitter.com"));
        } catch (RuntimeException unavailable) {
            return false;
        }
    }

    static void importCookies(String raw) throws IOException {
        if (raw == null || raw.trim().isEmpty()) {
            throw new IOException("请粘贴 auth_token 或 Cookie 内容。");
        }
        String text = raw.trim();
        String authToken = null;
        String ct0 = null;
        Matcher authMatch = AUTH_TOKEN_PAIR.matcher(text);
        if (authMatch.find()) {
            authToken = authMatch.group(1);
        } else if (BARE_TOKEN.matcher(text).matches()) {
            authToken = text;
        }
        if (authToken == null) {
            throw new IOException("未识别到有效的 auth_token，请检查粘贴的内容。");
        }
        Matcher ct0Match = CT0_PAIR.matcher(text);
        if (ct0Match.find()) ct0 = ct0Match.group(1);

        try {
            CookieManager cookies = CookieManager.getInstance();
            cookies.setAcceptCookie(true);
            cookies.setCookie("https://x.com",
                    "auth_token=" + authToken + "; Domain=.x.com; Path=/; Secure; HttpOnly");
            cookies.setCookie("https://twitter.com",
                    "auth_token=" + authToken + "; Domain=.twitter.com; Path=/; Secure; HttpOnly");
            if (ct0 != null) {
                cookies.setCookie("https://x.com",
                        "ct0=" + ct0 + "; Domain=.x.com; Path=/; Secure");
                cookies.setCookie("https://twitter.com",
                        "ct0=" + ct0 + "; Domain=.twitter.com; Path=/; Secure");
            }
            cookies.flush();
        } catch (RuntimeException unavailable) {
            throw new IOException("系统 WebView 不可用，无法保存登录状态。");
        }
        if (!loggedIn()) {
            throw new IOException("保存 Cookie 失败，请重试。");
        }
    }

    static void flush() {
        try {
            CookieManager.getInstance().flush();
        } catch (RuntimeException ignored) {
            // System WebView may be unavailable.
        }
    }

    static void logout(Runnable onDone) {
        try {
            CookieManager cookies = CookieManager.getInstance();
            cookies.removeAllCookies(ignored -> {
                cookies.flush();
                try {
                    WebStorage.getInstance().deleteAllData();
                } catch (RuntimeException ignoredStorage) {
                    // Best-effort cleanup.
                }
                if (onDone != null) onDone.run();
            });
        } catch (RuntimeException unavailable) {
            if (onDone != null) onDone.run();
        }
    }

    static String userAgent(Context context) {
        try {
            String agent = WebSettings.getDefaultUserAgent(context);
            if (agent != null && !agent.isEmpty()) {
                return agent.replace("; wv)", ")").replace("; wv;", ";");
            }
        } catch (RuntimeException ignored) {
            // Fall back to default mobile Chrome user agent.
        }
        return Http.USER_AGENT;
    }

    private static boolean hasAuthToken(String cookieHeader) {
        if (cookieHeader == null || cookieHeader.isEmpty()) return false;
        for (String part : cookieHeader.split(";")) {
            String trimmed = part.trim();
            if (trimmed.startsWith("auth_token=") && trimmed.length() > "auth_token=".length()) {
                return true;
            }
        }
        return false;
    }
}
