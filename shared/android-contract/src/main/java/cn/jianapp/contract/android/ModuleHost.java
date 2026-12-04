// SPDX-License-Identifier: Apache-2.0
package cn.jianapp.contract.android;

import android.app.Activity;
import cn.jianapp.contract.Request;
import cn.jianapp.contract.Response;
import cn.jianapp.contract.TaskUpdate;

/** In-process port supplied by the trusted host. Modules never depend on the app implementation. */
public interface ModuleHost {
    /** Fast, asynchronous status delivery. Never include credentials or raw input in a message. */
    void recordUpdate(String taskId, TaskUpdate update);
    /** Dedicated queue worker: acknowledge only after its terminal update is on disk. */
    default boolean recordDurableUpdate(String taskId, TaskUpdate update) { return false; }
    /** Must run on a worker after explicit host-user action; keeps real host authorization checks. */
    Response dispatchFromHostUi(Activity activity, Request request);
    /** Consumer has closed every reader of the staged input; safe before or after terminal update. */
    void releaseInput(String taskId);
}
