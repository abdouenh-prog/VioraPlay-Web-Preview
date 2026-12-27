package com.vioraplay.tv;

import android.content.Context;
import android.widget.FrameLayout;

/** A screen the page fills with JSON: sign-in, settings, search, loading; the TV one or the phone one. */
abstract class NatScreen extends FrameLayout {
    NatScreen(Context c) { super(c); }
    abstract void update(String json);
    void focusMain() { requestFocus(); }
    /** A message from the page (the sign-in screen shows it under its buttons). */
    void error(String msg) { }
}
