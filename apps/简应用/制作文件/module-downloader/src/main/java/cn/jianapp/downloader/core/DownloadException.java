package cn.jianapp.downloader.core;

import java.io.IOException;

/** A download failure with a stable, non-sensitive error code for callers. */
public final class DownloadException extends IOException {
    private static final long serialVersionUID = 1L;

    public enum Code {
        INVALID_SOURCE,
        INVALID_HEADER,
        INSECURE_REDIRECT,
        TOO_MANY_REDIRECTS,
        HTTP_STATUS,
        NETWORK,
        MALFORMED_RESPONSE,
        RESOURCE_CHANGED,
        RANGE_UNAVAILABLE,
        OUT_OF_SPACE,
        STORAGE,
        SIZE_MISMATCH
    }

    private final Code code;

    public DownloadException(Code code, String detail) {
        super(detail == null || detail.isEmpty() ? code.name() : code.name() + ": " + detail);
        this.code = code;
    }

    public DownloadException(Code code, String detail, Throwable cause) {
        super(detail == null || detail.isEmpty() ? code.name() : code.name() + ": " + detail, cause);
        this.code = code;
    }

    public Code code() {
        return code;
    }
}
