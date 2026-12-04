// SPDX-License-Identifier: Apache-2.0
package cn.jianapp.contract;

/** Independent user-consent gateway. Does not alter the same-signature v1 capability protocol. */
public final class AutomationProtocol {
    private AutomationProtocol() {}
    public static final int VERSION = 1;
    public static final String ACTION = "cn.jianapp.automation.REQUEST";
    public static final String COMPONENT = "cn.jianapp.ecosystem.AutomationGatewayActivity";
    public static final String TASK_AUTHORITY = "cn.jianapp.offline.automation.tasks";
    public static final String TASK_PROVIDER = "cn.jianapp.ecosystem.AutomationTaskProvider";
    public static final String PUBLIC_DOWNLOAD_AUTHORITY = "cn.jianapp.offline.automation.downloads";
    public static final String PUBLIC_DOWNLOAD_PROVIDER = "cn.jianapp.ecosystem.PublicDownloadProvider";
    public static final String ENQUEUE_CONFIRMED_DOWNLOAD = "downloads.enqueueConfirmed";
    public static final String REQUEST_JSON = "cn.jianapp.automation.REQUEST_JSON";
    public static final String RESPONSE_JSON = "cn.jianapp.automation.RESPONSE_JSON";
    public static final String LIST = "tools.list";
    public static final String AUTHORIZE = "tools.authorize";
    public static final String CALL = "tools.call";
    public static final String STATUS = "tasks.get";
    public static final String CANCEL = "tasks.cancel";
    public static final String BIND_RESOURCE = "resources.bind";
    public static final String CATALOG_SCOPE = "tools.catalog";
    public static final int MAX_REQUEST_CHARS = 49152;
    public static final int MAX_RESPONSE_CHARS = 262144;
}
