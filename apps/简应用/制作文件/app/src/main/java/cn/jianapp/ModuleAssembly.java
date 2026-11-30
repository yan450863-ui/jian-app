// SPDX-License-Identifier: Apache-2.0
package cn.jianapp;

import android.app.Activity;
import android.content.Context;
import cn.jianapp.contract.Capability;
import cn.jianapp.contract.CapabilityRegistry;
import cn.jianapp.contract.android.ModuleContribution;
import cn.jianapp.contract.android.ModuleHost;
import cn.jianapp.contract.android.InputConsumerContribution;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Host-owned explicit module allowlist. A contribution cannot silently take another module's ID. */
final class ModuleAssembly {
    private final List<ModuleContribution> contributions;
    private final Set<String> ready = Collections.synchronizedSet(new HashSet<>());
    private final Set<String> failed = Collections.synchronizedSet(new HashSet<>());
    private final java.util.concurrent.CountDownLatch initialized = new java.util.concurrent.CountDownLatch(1);

    ModuleAssembly(List<ModuleContribution> contributions) {
        Set<String> ids = new HashSet<>();
        for (ModuleContribution item : contributions) {
            if (item == null || ModuleCatalog.find(item.id()) == null || !ids.add(item.id()))
                throw new IllegalArgumentException("Unknown or duplicate module contribution");
        }
        this.contributions = Collections.unmodifiableList(new ArrayList<>(contributions));
    }

    void initialize(Context application, ModuleHost host) {
        try { for (ModuleContribution item : contributions) {
            if (ready.contains(item.id()) || failed.contains(item.id())) continue;
            try { item.initialize(application, host); ready.add(item.id()); }
            catch (RuntimeException unavailable) { failed.add(item.id()); } // Isolate failure; do not publish a partially initialized adapter.
        } } finally { initialized.countDown(); }
    }

    void register(Activity activity, CapabilityRegistry registry) {
        // First dispatch may race Application initialization. The caller is already on a worker.
        if (initialized.getCount() != 0) {
            if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper())
                throw new IllegalStateException("Module discovery must use a worker");
            try {
                if (!initialized.await(5, java.util.concurrent.TimeUnit.SECONDS)) throw new IllegalStateException("Module initialization pending");
            } catch (InterruptedException stopped) {
                Thread.currentThread().interrupt(); throw new IllegalStateException("Module initialization interrupted");
            }
        }
        for (ModuleContribution item : contributions) {
            if (!ready.contains(item.id())) continue;
            CapabilityRegistry local = new CapabilityRegistry();
            item.register(activity, local);
            for (Capability capability : local.list()) {
                ModuleCatalog.Definition owner = ModuleCatalog.forCapability(capability.id);
                if (owner == null || !item.id().equals(owner.id) || capability.specification == null)
                    throw new IllegalStateException("Capability does not belong to its reviewed module");
            }
            for (Capability capability : local.list()) registry.register(capability, local.get(capability.id).handler);
        }
    }

    boolean consumerReleased(Context application, String taskId, ModuleHost directHost) {
        // Do not require installed/ready: an old consumer can close after a resource pack change.
        for (ModuleContribution item : contributions) {
            if (item instanceof InputConsumerContribution
                    && ((InputConsumerContribution) item).consumerReleased(application, taskId, directHost)) return true;
        }
        return false;
    }

    void recoverConsumerReleases(Context application, ModuleHost directHost) {
        for (ModuleContribution item : contributions) {
            if (item instanceof InputConsumerContribution)
                ((InputConsumerContribution) item).recoverConsumerReleases(application, directHost);
        }
    }
}
