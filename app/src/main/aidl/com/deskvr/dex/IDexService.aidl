// DeX mode helper. Runs in its own process with Android's "shell" rights (started by Shizuku), so it
// can make trusted virtual displays, open apps on them and inject touches and keys there.
// Only DeskVR (the app that bound it) can call it.
package com.deskvr.dex;

import android.view.Surface;

interface IDexService {
    /** Shizuku's fixed code for "stop the helper process". */
    void destroy() = 16777114;

    /** Every display made through this helper is removed when [client] (DeskVR) dies. */
    void attach(IBinder client) = 1;

    /** New virtual display drawing into [surface]; returns its display id, or -1 (see lastError). */
    int createDisplay(String name, int width, int height, int dpi, in Surface surface, boolean desktop) = 2;
    /** New target for the picture (after DeskVR's GL context was recreated); null pauses drawing. */
    void setSurface(int displayId, in Surface surface) = 3;
    void releaseDisplay(int displayId) = 4;

    /** Opens an app ("package/activity") on a display. Returns "" when it opened, else the reason. */
    String launchApp(int displayId, String component, boolean freeform) = 5;
    /** Opens an http(s) address in the phone's browser on a display. "" or the reason. */
    String openUrl(int displayId, String url, boolean freeform) = 6;

    /** One finger: action is MotionEvent.ACTION_DOWN / MOVE / UP / CANCEL, x and y in display pixels. */
    void touch(int displayId, int action, float x, float y, long downTime) = 7;
    void key(int displayId, int action, int keyCode, int metaState, int repeat, long downTime) = 10;
    void text(int displayId, String text) = 11;

    /** Why the last call failed ("" if it didn't). */
    String lastError() = 12;
    /** Version of this helper (DeskVR's versionCode when it was started). */
    int version() = 13;

    /** What is playing on the phone, as Android's own "dumpsys media_session" text ("" if it can't be read). */
    String mediaSessions() = 14;
}
