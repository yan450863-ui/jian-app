// SPDX-License-Identifier: Apache-2.0
package cn.jianapp.contract.android;

import android.app.Activity;
import android.content.Context;
import cn.jianapp.contract.CapabilityRegistry;

/** Explicit compile-time contribution; never loaded from an untrusted archive or class name. */
public interface ModuleContribution {
    /** Stable host ModuleCatalog ID. */
    String id();
    /** Called once on the host initialization worker, with application context only. */
    default void initialize(Context application, ModuleHost host) {}
    /** Rebuild current availability and fresh handlers per request. Do not retain the Activity. */
    void register(Activity activity, CapabilityRegistry registry);
}
