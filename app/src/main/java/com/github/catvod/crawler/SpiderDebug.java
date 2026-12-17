package com.github.catvod.crawler;

import android.util.Log;

/** Jar spiders log through this; lines go to logcat (tag "Spider"). */
public class SpiderDebug {

    public static void log(Throwable th) {
        if (th != null) Log.w("Spider", th.getMessage() == null ? th.toString() : th.getMessage(), th);
    }

    public static void log(String msg) {
        if (msg != null) Log.i("Spider", msg);
    }
}
