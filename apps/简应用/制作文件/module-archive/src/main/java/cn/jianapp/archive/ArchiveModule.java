// SPDX-License-Identifier: Apache-2.0
package cn.jianapp.archive;

import android.app.Activity;
import android.content.Context;
import cn.jianapp.contract.CapabilityRegistry;
import cn.jianapp.contract.android.ModuleContribution;
import cn.jianapp.contract.android.ModuleHost;
import java.util.Arrays;

public final class ArchiveModule implements ModuleContribution {
    @Override public String id() { return "archive"; }
    @Override public void initialize(Context application, ModuleHost host) {
        ArchiveTasks.get(application).configure(host::recordUpdate, host::dispatchFromHostUi);
    }
    @Override public void register(Activity activity, CapabilityRegistry registry) {
        ArchiveTasks tasks = ArchiveTasks.get(activity);
        for (String id : Arrays.asList(ArchiveCapabilityHandler.CREATE, ArchiveCapabilityHandler.EXTRACT)) {
            registry.register(ArchiveCapabilityHandler.capability(id, tasks.hostEntryAvailable()), new ArchiveCapabilityHandler(activity, id));
        }
    }
}
