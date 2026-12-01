package com.oxydroid;

import android.content.Context;
import android.content.res.Resources;

import androidx.annotation.Nullable;
import androidx.annotation.StringRes;

/**
 * Localized strings for code paths that have no Context of their own.
 *
 * The Steam downloader and the cloud-sync workers run on background threads and produce the
 * on-screen status lines themselves, so they cannot call {@code getString()}. The app's Resources
 * are captured once in {@link OxyDroidApplication#onCreate()} and every lookup goes through here.
 *
 * Locales without their own copy fall back to the default (English) resource file, so the English
 * wording stays in {@code values/} and only the translated copy lives in {@code values-zh/}.
 */
public final class UiText {

    private static volatile Resources resources;

    private UiText() {}

    /** Capture the app's Resources. Called once, from the Application. */
    public static void init(@Nullable Context context) {
        if (context == null) return;
        Resources r = context.getApplicationContext().getResources();
        if (r != null) resources = r;
    }

    /** A localized string without arguments. */
    public static String s(@StringRes int id) {
        Resources r = resources;
        if (r == null) return "";
        try {
            return r.getString(id);
        } catch (Throwable t) {
            return "";
        }
    }

    /** A localized string with format arguments (%1$s, %2$d ...). */
    public static String s(@StringRes int id, Object... args) {
        Resources r = resources;
        if (r == null) return "";
        try {
            return r.getString(id, args);
        } catch (Throwable t) {
            // A broken format specifier must not take the download down — show the raw string.
            try {
                return r.getString(id);
            } catch (Throwable t2) {
                return "";
            }
        }
    }
}
