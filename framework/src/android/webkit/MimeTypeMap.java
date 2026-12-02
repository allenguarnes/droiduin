/*
 * Copyright (C) 2007 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
// Derived from AOSP frameworks/base/core/java/android/webkit/MimeTypeMap.java @ android-15.0.0_r36

package android.webkit;

import java.util.HashMap;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * File extensions to MIME types and back, from a built-in table of the common types (the
 * first extension listed for a type is the one {@link #getExtensionFromMimeType} returns),
 * then the host JDK's file name map for other extensions.
 */
public class MimeTypeMap {
    private static final String[] TABLE = {
        "text/html", "html", "htm", "xhtml",
        "text/plain", "txt", "text", "log", "conf",
        "text/css", "css",
        "text/javascript", "js", "mjs",
        "application/json", "json",
        "text/xml", "xml",
        "text/csv", "csv",
        "text/markdown", "md", "markdown",
        "text/calendar", "ics",
        "text/x-vcard", "vcf",
        "application/pdf", "pdf",
        "application/zip", "zip",
        "application/gzip", "gz",
        "application/x-tar", "tar",
        "application/x-7z-compressed", "7z",
        "application/rtf", "rtf",
        "application/epub+zip", "epub",
        "application/wasm", "wasm",
        "application/vnd.android.package-archive", "apk",
        "application/msword", "doc",
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document", "docx",
        "application/vnd.ms-excel", "xls",
        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "xlsx",
        "application/vnd.ms-powerpoint", "ppt",
        "application/vnd.openxmlformats-officedocument.presentationml.presentation", "pptx",
        "application/vnd.oasis.opendocument.text", "odt",
        "application/vnd.oasis.opendocument.spreadsheet", "ods",
        "application/octet-stream", "bin",
        "image/png", "png",
        "image/jpeg", "jpg", "jpeg", "jpe",
        "image/gif", "gif",
        "image/webp", "webp",
        "image/svg+xml", "svg", "svgz",
        "image/bmp", "bmp",
        "image/x-icon", "ico",
        "image/heic", "heic",
        "image/heif", "heif",
        "image/avif", "avif",
        "audio/mpeg", "mp3",
        "audio/ogg", "ogg", "oga", "opus",
        "audio/x-wav", "wav",
        "audio/flac", "flac",
        "audio/mp4", "m4a",
        "audio/aac", "aac",
        "audio/midi", "mid", "midi",
        "video/mp4", "mp4", "m4v",
        "video/webm", "webm",
        "video/x-matroska", "mkv",
        "video/3gpp", "3gp",
        "video/quicktime", "mov",
        "font/woff", "woff",
        "font/woff2", "woff2",
        "font/ttf", "ttf",
        "font/otf", "otf",
    };
    /** After TABLE, which its constructor reads. */
    private static final MimeTypeMap SINGLETON = new MimeTypeMap();
    private final HashMap<String, String> mTypes = new HashMap<>();
    private final HashMap<String, String> mExtensions = new HashMap<>();

    MimeTypeMap() {
        String type = null;
        for (String entry : TABLE) {
            if (entry.indexOf('/') >= 0) {
                type = entry;
                continue;
            }
            mTypes.putIfAbsent(entry, type);
            mExtensions.putIfAbsent(type, entry);
        }
    }

    public static MimeTypeMap getSingleton() {
        return SINGLETON;
    }

    /** AOSP's: the extension of a URL's file name, or "" when it has odd characters. */
    public static String getFileExtensionFromUrl(String url) {
        if (url != null && !url.isEmpty()) {
            int fragment = url.lastIndexOf('#');
            if (fragment > 0) {
                url = url.substring(0, fragment);
            }
            int query = url.lastIndexOf('?');
            if (query > 0) {
                url = url.substring(0, query);
            }
            int filenamePos = url.lastIndexOf('/');
            String filename = 0 <= filenamePos ? url.substring(filenamePos + 1) : url;
            if (!filename.isEmpty() && Pattern.matches("[a-zA-Z_0-9\\.\\-\\(\\)\\%]+", filename)) {
                int dotPos = filename.lastIndexOf('.');
                if (0 <= dotPos) {
                    return filename.substring(dotPos + 1);
                }
            }
        }
        return "";
    }

    public String getExtensionFromMimeType(String mimeType) {
        return mimeType == null || mimeType.isEmpty() ? null
                : mExtensions.get(mimeType.toLowerCase(Locale.ROOT));
    }

    public String getMimeTypeFromExtension(String extension) {
        if (extension == null || extension.isEmpty()) {
            return null;
        }
        String ext = extension.toLowerCase(Locale.ROOT);
        String type = mTypes.get(ext);
        return type != null ? type : java.net.URLConnection.getFileNameMap().getContentTypeFor("x." + ext);
    }

    public boolean hasExtension(String extension) {
        return getMimeTypeFromExtension(extension) != null;
    }

    public boolean hasMimeType(String mimeType) {
        return getExtensionFromMimeType(mimeType) != null;
    }
}
