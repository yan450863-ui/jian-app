package cn.jianapp.contract;

/** Stable wire names. The host manifest, not this library, owns the signature permission. */
public final class Protocol {
    private Protocol() {}
    public static final int MIN_VERSION = 1;
    public static final int MAX_VERSION = 1;
    public static final String HOST_PACKAGE = "cn.jianapp.offline";
    public static final String GATEWAY_ACTIVITY = "cn.jianapp.ecosystem.CapabilityGatewayActivity";
    public static final String PERMISSION = "cn.jianapp.permission.USE_CAPABILITIES";
    public static final String ACTION = "cn.jianapp.ecosystem.action.REQUEST";
    public static final String REQUEST_EXTRA = "cn.jianapp.ecosystem.REQUEST";
    public static final String RESPONSE_EXTRA = "cn.jianapp.ecosystem.RESPONSE";
    public static final String LIST = "capability.list";
    public static final String GET = "capability.get";
    public static final String START = "task.start";
    public static final String STATUS = "task.status";
    public static final String CANCEL = "task.cancel";
    public static final String DOWNLOAD_HTTP = "download.http";
    public static final String DOWNLOAD_PUBLIC_ATTACHMENT = "download.public.attachment";
    public static final String FILE_VIEW = "file.view";
    public static final String MEDIA_PLAY = "media.play";
    public static final String VIDEO_CONVERT = "video.convert";
    public static final String DOCUMENT_EDIT = "document.edit";

    public static int negotiate(int min, int max) {
        if (min < 1 || max < min) return 0;
        int selected = Math.min(max, MAX_VERSION);
        return selected >= Math.max(min, MIN_VERSION) ? selected : 0;
    }
}
