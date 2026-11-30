// SPDX-License-Identifier: Apache-2.0
package cn.jianapp.archive;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import cn.jianapp.ArchiveActivity;
import java.util.ArrayList;
import java.util.List;

/** In-host entry only. These extras carry identity, never fabricate URI permissions. */
public final class ArchiveEntry {
    public static final String MODE = "cn.jianapp.archive.MODE";
    public static final String SOURCES = "cn.jianapp.archive.SOURCES";
    public static final String SOURCE_TREE = "cn.jianapp.archive.SOURCE_TREE";
    public static final String TASK = "cn.jianapp.archive.TASK";
    public static final int MAX_SELECTION = 256;

    private ArchiveEntry() { }

    public static void create(Activity activity, List<Uri> sources, Uri sourceTree) {
        requireSelection(sources);
        ArrayList<Uri> copy = new ArrayList<>();
        for (Uri uri : sources) { requireContent(uri); if (!copy.contains(uri)) copy.add(uri); }
        Intent intent = new Intent(activity, ArchiveActivity.class).putExtra(MODE, "create")
                .putParcelableArrayListExtra(SOURCES, copy);
        if (sourceTree != null) { requireContent(sourceTree); intent.putExtra(SOURCE_TREE, sourceTree); }
        activity.startActivity(intent);
    }

    public static void extract(Activity activity, Uri archive, Uri sourceTree) {
        requireContent(archive);
        ArrayList<Uri> input = new ArrayList<>(); input.add(archive);
        Intent intent = new Intent(activity, ArchiveActivity.class).putExtra(MODE, "extract")
                .putParcelableArrayListExtra(SOURCES, input);
        if (sourceTree != null) { requireContent(sourceTree); intent.putExtra(SOURCE_TREE, sourceTree); }
        activity.startActivity(intent);
    }

    public static void open(Activity activity) { activity.startActivity(new Intent(activity, ArchiveActivity.class)); }

    public static void requireContent(Uri uri) {
        if (uri == null || !"content".equals(uri.getScheme()) || uri.getAuthority() == null
                || uri.getAuthority().isEmpty() || uri.toString().length() > 8192 || uri.getUserInfo() != null)
            throw new IllegalArgumentException("请从系统文件选择器选择来源");
    }

    public static void requireSelection(List<Uri> sources) {
        if (sources == null || sources.isEmpty() || sources.size() > MAX_SELECTION)
            throw new IllegalArgumentException("请选择 1 至 256 个文件或目录");
        int length = 0;
        for (Uri uri : sources) {
            requireContent(uri); length += uri.toString().length();
            if (length > 65_536) throw new IllegalArgumentException("所选路径过多，请分批操作");
        }
    }
}
