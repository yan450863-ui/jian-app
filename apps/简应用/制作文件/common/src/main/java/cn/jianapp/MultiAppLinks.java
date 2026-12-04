// SPDX-License-Identifier: Apache-2.0
package cn.jianapp;

import android.content.Context;

/** Admission switch, independent of persisted tasks and per-capability consent. */
public final class MultiAppLinks {
    private MultiAppLinks() { }
    public static boolean enabled(Context context) {
        return context.getSharedPreferences("multiapp-link-v1", Context.MODE_PRIVATE).getBoolean("enabled", false);
    }
    public static void setEnabled(Context context, boolean enabled) {
        if (!context.getSharedPreferences("multiapp-link-v1", Context.MODE_PRIVATE).edit().putBoolean("enabled", enabled).commit())
            throw new IllegalStateException("联通设置未保存");
    }
}
