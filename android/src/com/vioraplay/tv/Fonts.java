package com.vioraplay.tv;

import android.content.Context;
import android.graphics.Typeface;
import android.widget.TextView;

/** The app's letters: IBM Plex Sans Arabic (Arabic and Latin, SIL Open Font License), regular and bold.
 *  Signs it does not have (★ ▶) come from the system font by themselves. */
final class Fonts {
    private static Typeface reg = Typeface.DEFAULT, bold = Typeface.DEFAULT_BOLD;

    static void init(Context c) {
        try {
            reg = Typeface.createFromAsset(c.getAssets(), "fonts/px400.ttf");
            bold = Typeface.createFromAsset(c.getAssets(), "fonts/px700.ttf");
        } catch (Throwable e) { reg = Typeface.DEFAULT; bold = Typeface.DEFAULT_BOLD; }
    }

    static Typeface reg() { return reg; }
    static Typeface bold() { return bold; }
    static Typeface of(boolean b) { return b ? bold : reg; }

    /** a new text with the app's letters */
    static <T extends TextView> T tv(T t) { t.setTypeface(reg); return t; }
}
