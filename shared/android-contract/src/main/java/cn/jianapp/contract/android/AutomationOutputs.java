// SPDX-License-Identifier: Apache-2.0
package cn.jianapp.contract.android;

import android.content.ContentResolver;
import android.net.Uri;
import android.os.Bundle;
import java.util.Map;

/** Directory results stay behind revocable task-owned output URIs. Each page returns at most 100 children. */
public final class AutomationOutputs {
    private AutomationOutputs() {}
    public static Map<String, Object> list(ContentResolver resolver, Uri directory, int offset) {
        if (offset < 0 || offset > 20000) throw new IllegalArgumentException("Invalid directory offset");
        Bundle args = new Bundle(); args.putString("uri", directory.toString()); args.putInt("offset", offset);
        Bundle result = resolver.call(directory, "listChildren", null, args);
        if (result == null || result.size() != 1 || !(result.get("json") instanceof String)) throw new IllegalArgumentException("Missing directory result");
        return AutomationCodec.parseObject(result.getString("json"), cn.jianapp.contract.AutomationProtocol.MAX_RESPONSE_CHARS);
    }
}
