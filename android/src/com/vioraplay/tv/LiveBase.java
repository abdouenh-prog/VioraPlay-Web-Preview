package com.vioraplay.tv;

import android.content.Context;
import android.widget.FrameLayout;

/** What MainActivity asks of a live TV screen: the TV one or the phone one. */
abstract class LiveBase extends FrameLayout {
    LiveBase(Context c) { super(c); }
    /** The player shows a picture. */
    abstract void onReady();
    /** The channel would not play. */
    abstract void failed();
    /** Leave the screen (the back key, or the app going away). */
    abstract void close();
}
