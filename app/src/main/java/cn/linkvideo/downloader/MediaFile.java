package cn.linkvideo.downloader;

import java.net.URI;

final class MediaFile {
    final URI url;
    final String referer;
    final String title;
    final Links.Platform platform;
    final String mime;
    final String extension;

    MediaFile(URI url, String referer, String title, Links.Platform platform, String mime,
              String extension) {
        this.url = url;
        this.referer = referer;
        this.title = title;
        this.platform = platform;
        this.mime = mime;
        this.extension = extension;
    }
}
