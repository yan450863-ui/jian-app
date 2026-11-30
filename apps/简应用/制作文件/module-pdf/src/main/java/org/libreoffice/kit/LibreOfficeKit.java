/* -*- Mode: Java; tab-width: 4; indent-tabs-mode: nil; c-basic-offset: 4 -*- */
/*
 * This file is part of the LibreOffice project.
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at http://mozilla.org/MPL/2.0/.
 */

package org.libreoffice.kit;

import android.app.Activity;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.res.AssetManager;
import android.util.Log;

import java.nio.ByteBuffer;
import java.io.File;

// Native methods in this class are all implemented in
// sal/android/lo-bootstrap.c as the lo-bootstrap library is loaded with
// cn.jianapp.ModuleRuntime.loadPdfLibrary() and Android's JNI works only to such libraries, it
// seems.
public final class LibreOfficeKit
{
    private static String LOGTAG = LibreOfficeKit.class.getSimpleName();
    private static AssetManager mgr;

    // private constructor because instantiating would be meaningless
    private LibreOfficeKit() {
    }

    // Trigger library initialization - as this is done automatically by executing the "static" block, this method remains empty. However we need this to manually (at the right time) can force library initialization.
    public static void initializeLibrary() {
    }

    // Trigger initialization on the JNI - LOKit side.
    private static native boolean initializeNative(String dataDir, String cacheDir, String apkFile, AssetManager mgr);

    public static native ByteBuffer getLibreOfficeKitHandle();

    // Wrapper for putenv()
    public static native void putenv(String string);

    // A method that starts a thread to redirect stdout and stderr writes to
    // the Android logging mechanism, or stops the redirection.
    public static native void redirectStdio(boolean state);

    static boolean initializeDone = false;

    // This init() method should be called from the upper Java level of
    // LO-based apps.
    public static synchronized void init(Activity activity)
    {
        init(activity, new File(activity.getApplicationInfo().dataDir));
    }

    // Jian app adaptation: use an application Context and an isolated private
    // engine directory. JNI names/signatures remain identical to upstream.
    public static synchronized void init(Context context, File engineDirectory)
    {
        if (initializeDone) {
            return;
        }

        mgr = context.getResources().getAssets();

        String dataDir = engineDirectory.getAbsolutePath();
        Log.i(LOGTAG, String.format("Initializing LibreOfficeKit, dataDir=%s\n", dataDir));

        redirectStdio(false);

        String cacheDir = context.getCacheDir().getAbsolutePath();
        String apkFile = context.getPackageResourcePath();

        if (!initializeNative(dataDir, cacheDir, apkFile, mgr)) {
            throw new IllegalStateException("LibreOffice native initialization failed");
        }
        initializeDone = true;
    }

    // Now with static loading we always have all native code in one native
    // library which we always call liblo-native-code.so, regardless of the
    // app. The library has already been unpacked into /data/data/<app
    // name>/lib at installation time by the package manager.
    static {
        NativeLibLoader.load();
    }
}

class NativeLibLoader {
        private static boolean done = false;

        protected static synchronized void load() {
            if (done)
                return;
            cn.jianapp.ModuleRuntime.loadPdfLibrary("nspr4");
            cn.jianapp.ModuleRuntime.loadPdfLibrary("plds4");
            cn.jianapp.ModuleRuntime.loadPdfLibrary("plc4");
            cn.jianapp.ModuleRuntime.loadPdfLibrary("nssutil3");
            cn.jianapp.ModuleRuntime.loadPdfLibrary("freebl3");
            cn.jianapp.ModuleRuntime.loadPdfLibrary("sqlite3");
            cn.jianapp.ModuleRuntime.loadPdfLibrary("softokn3");
            cn.jianapp.ModuleRuntime.loadPdfLibrary("nss3");
            cn.jianapp.ModuleRuntime.loadPdfLibrary("nssckbi");
            cn.jianapp.ModuleRuntime.loadPdfLibrary("nssdbm3");
            cn.jianapp.ModuleRuntime.loadPdfLibrary("smime3");
            cn.jianapp.ModuleRuntime.loadPdfLibrary("ssl3");

            cn.jianapp.ModuleRuntime.loadPdfLibrary("c++_shared");
            cn.jianapp.ModuleRuntime.loadPdfLibrary("lo-native-code");
            done = true;
        }
}

/* vim:set shiftwidth=4 softtabstop=4 expandtab: */

