package com.vioraplay.tv;

import android.content.Context;
import android.widget.FrameLayout;

/** What MainActivity asks of a films / series screen: the TV one or the phone one. */
abstract class VodBase extends FrameLayout {
    VodBase(Context c) { super(c); }
    abstract void onReady();
    abstract void failed();
    abstract void ended();
    /** The page found the details of a title. */
    abstract void onInfo(String id, String json);
    abstract void close();
    /** 0 the list, 1 a title's page, 2 playing. */
    abstract int mode();
    /** A subtitle line to show over the picture ("" for none). */
    void cue(String text) { }
}
