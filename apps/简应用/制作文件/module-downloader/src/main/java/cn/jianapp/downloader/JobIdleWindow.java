// SPDX-License-Identifier: Apache-2.0
package cn.jianapp.downloader;

/** Receives the scheduler's monotonic time after each queue/receipt check. */
final class JobIdleWindow {
    private final long delay;
    private long since = -1;
    JobIdleWindow(long delay) { this.delay = delay; }
    boolean mayFinish(boolean busy, long now) {
        if (busy) { since = -1; return false; }
        if (since < 0) since = now;
        return now - since >= delay;
    }
}
