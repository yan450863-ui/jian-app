// SPDX-License-Identifier: Apache-2.0
package cn.jianapp;

import android.app.Activity;
import cn.jianapp.contract.CapabilityRegistry;
import cn.jianapp.contract.android.ModuleContribution;

public final class ViewerModule implements ModuleContribution {
    @Override public String id() { return "viewer"; }
    @Override public void register(Activity activity, CapabilityRegistry registry) {
        registry.register(ViewerCapabilityHandler.capability(), new ViewerCapabilityHandler(activity));
    }
}
