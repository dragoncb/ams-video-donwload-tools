package cn.linkvideo.downloader;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class Http {
    static final String USER_AGENT = "Mozilla/5.0 (Linux; Android 13; Mobile) "
            + "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/132.0.0.0 Mobile Safari/537.36";
    private static final Pattern CHARSET = Pattern.compile("charset=[\"']?([\\w-]+)",
            Pattern.CASE_INSENSITIVE);
    private static final int PAGE_LIMIT = 6 * 1024 * 1024;

    static Response open(URI url, String referer, boolean probe, Links.Platform pagePlatform,
                         byte[] form) throws IOException {
        for (int redirects = 0; redirects <= 8; redirects++) {
            if (pagePlatform != null && Links.platform(url) != pagePlatform) {
                throw new IOException("链接跳转到了其他网站");
            }
            HttpURLConnection connection = (HttpURLConnection) url.toURL().openConnection();
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(7000);
            connection.setReadTimeout(7000);
            connection.setRequestProperty("User-Agent", USER_AGENT);
            connection.setRequestProperty("Accept-Language", "zh-CN,zh;q=0.9");
            if (referer != null) connection.setRequestProperty("Referer", referer);
            if (probe) {
                connection.setRequestProperty("Range", "bytes=0-511");
                connection.setRequestProperty("Accept-Encoding", "identity");
            }
            boolean keepOpen = false;
            try {
                if (form != null) {
                    connection.setRequestMethod("POST");
                    connection.setDoOutput(true);
                    connection.setFixedLengthStreamingMode(form.length);
                    connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
                    connection.setRequestProperty("Accept", "application/json, text/plain, */*");
                    try (java.io.OutputStream output = connection.getOutputStream()) {
                        output.write(form);
                    }
                }
                int status = connection.getResponseCode();
                if (status == 301 || status == 302 || status == 303 || status == 307 || status == 308) {
                    String location = connection.getHeaderField("Location");
                    if (location == null || (form != null && (status == 307 || status == 308))) {
                        throw new IOException("无法打开跳转链接");
                    }
                    url = Links.https(url.resolve(location.replace(" ", "%20")).toString());
                    if (url == null) throw new IOException("无法打开跳转链接");
                    form = null;
                    continue;
                }
                if (status < 200 || status >= 300) {
                    throw new IOException("网站返回 HTTP " + status);
                }
                InputStream input = connection.getInputStream();
                keepOpen = true;
                return new Response(url, connection, input);
            } finally {
                if (!keepOpen) connection.disconnect();
            }
        }
        throw new IOException("链接跳转次数过多");
    }

    static Page page(URI url, String referer, Links.Platform platform, byte[] form)
            throws IOException {
        try (Response response = open(url, referer, false, platform, form)) {
            byte[] bytes = read(response.input, PAGE_LIMIT + 1);
            if (bytes.length > PAGE_LIMIT) throw new IOException("页面内容过大");
            String type = response.connection.getContentType();
            Charset charset = StandardCharsets.UTF_8;
            if (type != null) {
                Matcher matcher = CHARSET.matcher(type);
                if (matcher.find()) {
                    try {
                        charset = Charset.forName(matcher.group(1));
                    } catch (IllegalArgumentException ignored) {
                        // Fall back to UTF-8 for unsupported declarations.
                    }
                }
            }
            return new Page(response.url, new String(bytes, charset));
        }
    }

    static byte[] read(InputStream input, int max) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream(Math.min(max, 8192));
        byte[] chunk = new byte[Math.min(max, 8192)];
        while (buffer.size() < max) {
            int count = input.read(chunk, 0, Math.min(chunk.length, max - buffer.size()));
            if (count < 0) break;
            buffer.write(chunk, 0, count);
        }
        return buffer.toByteArray();
    }

    static final class Page {
        final URI url;
        final String body;

        Page(URI url, String body) {
            this.url = url;
            this.body = body;
        }
    }

    static final class Response implements AutoCloseable {
        final URI url;
        final HttpURLConnection connection;
        final InputStream input;

        Response(URI url, HttpURLConnection connection, InputStream input) {
            this.url = url;
            this.connection = connection;
            this.input = input;
        }

        @Override
        public void close() throws IOException {
            try {
                input.close();
            } finally {
                connection.disconnect();
            }
        }
    }
}
