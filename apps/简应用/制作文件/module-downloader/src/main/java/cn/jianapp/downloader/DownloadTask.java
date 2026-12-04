package cn.jianapp.downloader;

import java.util.LinkedHashMap;
import java.util.Map;

/** Public snapshots intentionally contain neither source URL nor request credentials. */
public final class DownloadTask {
    public enum State { QUEUED, RUNNING, PAUSED, COMPLETED, FAILED, CANCELLED }
    public String id, name, mime = "application/octet-stream", error = "";
    public State state = State.QUEUED;
    public long done, total = -1, created;
    public boolean hls;
    public boolean retryable;
    public boolean inSelectedFolder;
    String source, requestedName, resultPath, convertedPath, externalId;
    String destination, documentUri = "", documentVersion = "";
    boolean cancelPending, publicOnly, background, everStarted;
    final Map<String,String> headers = new LinkedHashMap<>();

    DownloadTask copy() {
        DownloadTask t = new DownloadTask();
        t.id=id; t.name=name; t.mime=mime; t.error=error; t.state=state;
        t.done=done; t.total=total; t.created=created; t.hls=hls;
        t.background=background;t.cancelPending=cancelPending;t.everStarted=everStarted;
        t.inSelectedFolder = destination != null && !destination.isEmpty();
        t.retryable=source!=null&&!source.isEmpty()&&!cancelPending;
        return t;
    }
    public boolean active() { return state==State.QUEUED || state==State.RUNNING; }
}
