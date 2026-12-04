// SPDX-License-Identifier: Apache-2.0
package cn.jianapp.contract;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** Legacy v1 operations described once; new modules supply their own CapabilitySpec. */
public final class StandardCapabilities {
    private static final Map<String, CapabilitySpec> SPECS;
    static {
        Map<String, CapabilitySpec> specs = new LinkedHashMap<>();
        add(specs, new CapabilitySpec(Protocol.DOWNLOAD_HTTP, "下载文件",
                "下载已授权的 HTTP/HTTPS 资源。完成时返回可读取的 content URI；网络及凭据使用须已授权。",
                CapabilitySpec.Completion.BACKGROUND_RESULT,
                Arrays.asList(CapabilitySpec.Effect.NETWORK, CapabilitySpec.Effect.CREATE_OUTPUT),
                ParameterSpec.fileName("fileName", "输出显示名，不能含目录或路径", false),
                ParameterSpec.text("userAgent", "已授权请求的 User-Agent", false, true, 24576),
                ParameterSpec.httpUrl("referer", "已授权请求的来源地址", false),
                ParameterSpec.text("cookie", "已授权当前资源的 Cookie，不可写入诊断日志", false, true, 24576)));
        add(specs, new CapabilitySpec(Protocol.DOWNLOAD_PUBLIC_ATTACHMENT, "下载公开附件",
                "仅下载无需登录的公开 HTTP/HTTPS 文件；不接受凭据、查询参数或非公网地址。",
                CapabilitySpec.Completion.BACKGROUND_RESULT,
                Arrays.asList(CapabilitySpec.Effect.NETWORK, CapabilitySpec.Effect.CREATE_OUTPUT),
                ParameterSpec.fileName("fileName", "输出显示名，不能含目录或路径", false)));
        add(specs, new CapabilitySpec(Protocol.FILE_VIEW, "打开文件查看",
                "将可读 content URI 交给查看界面。完成仅表示交接，不表示用户已读完或文件已转换。",
                CapabilitySpec.Completion.INTERACTIVE_HANDOFF,
                Arrays.asList(CapabilitySpec.Effect.READ_INPUT, CapabilitySpec.Effect.OPEN_UI)));
        add(specs, new CapabilitySpec(Protocol.DOCUMENT_EDIT, "打开文档编辑",
                "打开文档编辑界面，输入默认只读、输出另存。完成仅表示界面交接，不代表修改或保存完成。",
                CapabilitySpec.Completion.INTERACTIVE_HANDOFF,
                Arrays.asList(CapabilitySpec.Effect.READ_INPUT, CapabilitySpec.Effect.OPEN_UI)));
        add(specs, new CapabilitySpec(Protocol.MEDIA_PLAY, "打开媒体播放",
                "交给播放器处理授权文件或网址。完成仅表示交接，不能推断媒体播放结束。",
                CapabilitySpec.Completion.INTERACTIVE_HANDOFF,
                Arrays.asList(CapabilitySpec.Effect.READ_INPUT, CapabilitySpec.Effect.NETWORK,
                        CapabilitySpec.Effect.OPEN_UI),
                ParameterSpec.unsignedDecimal("positionMs", "起始位置的毫秒数字符串；播放器仍会核对可支持范围", false, 18)));
        add(specs, new CapabilitySpec(Protocol.VIDEO_CONVERT, "转换媒体",
                "转换可读 content URI，后台执行并返回新输出 URI。实际可用格式以当前引擎为准。",
                CapabilitySpec.Completion.BACKGROUND_RESULT,
                Arrays.asList(CapabilitySpec.Effect.READ_INPUT, CapabilitySpec.Effect.CREATE_OUTPUT),
                ParameterSpec.choice("outputFormat", "输出封装格式", false,
                        Arrays.asList("mp4", "webm", "mkv", "mp3")),
                ParameterSpec.choice("audioOnly", "是否仅导出音频，传字符串 true 或 false", false,
                        Arrays.asList("true", "false"))));
        SPECS = Collections.unmodifiableMap(specs);
    }

    private StandardCapabilities() {}
    private static void add(Map<String, CapabilitySpec> specs, CapabilitySpec value) { specs.put(value.id, value); }
    public static CapabilitySpec find(String id) { return SPECS.get(id); }
}
