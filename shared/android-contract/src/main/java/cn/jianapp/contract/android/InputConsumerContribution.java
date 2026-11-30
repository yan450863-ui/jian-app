// SPDX-License-Identifier: Apache-2.0
package cn.jianapp.contract.android;

import android.content.Context;

/** Optional persistent input-consumer lifecycle, called on a host worker except startup recovery. */
public interface InputConsumerContribution extends ModuleContribution {
    /** True if this module owns the journal entry, even when it must retain an uncertain input. */
    boolean consumerReleased(Context application, String taskId, ModuleHost directHost);
    /** Must work before initialize and without an installed resource pack; only replay durable release evidence. */
    void recoverConsumerReleases(Context application, ModuleHost directHost);
}
