package cn.linkvideo.downloader;

import java.net.URI;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class Links {
    private static final Pattern LINK = Pattern.compile("https?://[^\\s\\p{Z}<>\\\"'，。！？、；）】》」]+",
            Pattern.CASE_INSENSITIVE);

    enum Platform {
        DOUYIN("抖音"), KUAISHOU("快手"), BILIBILI("B 站"), WEIBO("微博"),
        XIAOHONGSHU("小红书"), X("X"), DIRECT("视频直链");

        final String label;

        Platform(String label) {
            this.label = label;
        }
    }

    static URI fromShare(CharSequence text) {
        if (text == null) return null;
        Matcher links = LINK.matcher(text);
        URI first = null;
        while (links.find()) {
            URI uri = https(links.group().replaceFirst("[),.!;]+$", ""));
            if (uri == null) continue;
            if (platform(uri) != Platform.DIRECT) return uri;
            if (first == null) first = uri;
        }
        return first;
    }

    static URI https(String text) {
        try {
            URI uri = URI.create(text);
            if ("http".equalsIgnoreCase(uri.getScheme())) {
                uri = URI.create("https:" + text.substring(text.indexOf(':') + 1));
            }
            if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null
                    || uri.getRawUserInfo() != null) return null;
            int fragment = uri.toString().indexOf('#');
            return fragment < 0 ? uri : URI.create(uri.toString().substring(0, fragment));
        } catch (IllegalArgumentException error) {
            return null;
        }
    }

    static Platform platform(URI uri) {
        String host = uri.getHost().toLowerCase(Locale.ROOT);
        if (under(host, "douyin.com") || under(host, "iesdouyin.com")) return Platform.DOUYIN;
        if (under(host, "kuaishou.com") || under(host, "gifshow.com")
                || under(host, "chenzhongtech.com") || host.equals("k.kwai.com")) {
            return Platform.KUAISHOU;
        }
        if (under(host, "bilibili.com") || host.equals("b23.tv") || host.equals("bili2233.cn")) {
            return Platform.BILIBILI;
        }
        if (under(host, "weibo.com") || under(host, "weibo.cn") || host.equals("t.cn")) {
            return Platform.WEIBO;
        }
        if (under(host, "xiaohongshu.com") || under(host, "xhslink.com") || under(host, "xhscdn.com")) {
            return Platform.XIAOHONGSHU;
        }
        if (under(host, "x.com") || under(host, "twitter.com") || host.equals("t.co")) return Platform.X;
        return Platform.DIRECT;
    }

    private static boolean under(String host, String domain) {
        return host.equals(domain) || host.endsWith("." + domain);
    }
}
