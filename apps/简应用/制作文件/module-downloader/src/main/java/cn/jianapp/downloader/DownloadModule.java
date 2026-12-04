// SPDX-License-Identifier: Apache-2.0
package cn.jianapp.downloader;

import android.app.Activity;
import android.content.Context;
import cn.jianapp.contract.*;
import cn.jianapp.contract.android.ModuleContribution;
import cn.jianapp.contract.android.ModuleHost;
import java.util.Arrays;
import java.util.Collections;

public final class DownloadModule implements ModuleContribution {
    @Override public String id() { return "downloader"; }
    @Override public void initialize(Context application, ModuleHost host) {
        Downloads.get(application).setTaskUpdateListener(host::recordUpdate);
        Downloads.get(application).setTerminalUpdateListener(host::recordDurableUpdate);
    }
    @Override public void register(Activity activity, CapabilityRegistry registry) {
        registry.register(new Capability(Protocol.DOWNLOAD_HTTP, "module.downloader", 1,
                Protocol.MIN_VERSION, Protocol.MAX_VERSION, true, "", Arrays.asList("http", "https"),
                Collections.singletonList("*/*"), true), new DownloadCapabilityHandler(activity));
        registry.register(publicAttachment(), new DownloadCapabilityHandler(activity));
    }
    public static Capability publicAttachment() {
        return new Capability(Protocol.DOWNLOAD_PUBLIC_ATTACHMENT, "module.downloader", 1,
                Protocol.MIN_VERSION, Protocol.MAX_VERSION, true, "", Arrays.asList("http", "https"),
                Collections.singletonList("*/*"), true);
    }
}
