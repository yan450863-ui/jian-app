// SPDX-License-Identifier: Apache-2.0
package cn.jianapp;

import android.app.Activity;
import android.content.Context;
import cn.jianapp.contract.*;
import cn.jianapp.contract.android.ModuleContribution;
import cn.jianapp.contract.android.ModuleHost;
import java.util.Arrays;
import java.util.Collections;

public final class ConverterModule implements ModuleContribution {
    @Override public String id() { return "converter"; }
    @Override public void initialize(Context application, ModuleHost host) {
        VideoConversions.get(application).configure(host::recordUpdate, host::dispatchFromHostUi);
    }
    @Override public void register(Activity activity, CapabilityRegistry registry) {
        if (!ModuleDataStore.installed(activity, "video") && !ModuleDataStore.installed(activity, "bili")) return;
        VideoConversions conversions = VideoConversions.get(activity);
        boolean available = conversions.isReady() && !ModuleRuntime.needsRestart("video") && !ModuleRuntime.needsRestart("bili");
        registry.register(new Capability(Protocol.VIDEO_CONVERT, "video",
                Math.max(ModuleDataStore.metadata(activity, "video").optLong("versionCode", 0),
                        ModuleDataStore.metadata(activity, "bili").optLong("versionCode", 0)),
                1, 1, available, available ? "" : "转换状态恢复中，或更新引擎后需重新打开应用。",
                Collections.singletonList("content"), Arrays.asList("video/*", "audio/*", "application/ogg", "application/mp4",
                        "application/octet-stream", "application/vnd.apple.mpegurl", "application/x-mpegurl"), true),
                new VideoConvertHandler(activity));
    }
}
