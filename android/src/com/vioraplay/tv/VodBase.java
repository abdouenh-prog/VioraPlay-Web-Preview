package com.vioraplay.tv;

import android.content.Context;
import android.widget.FrameLayout;

/** What MainActivity asks of a films / series screen: the TV one or the phone one. */
abstract class VodBase extends FrameLayout {
    /** "AR - Mine (2016)" with 2016 shown under it: "AR - Mine", so the name has the room */
    static String noYear(String name, String year) {
        if (year == null || year.isEmpty() || name == null) return name;
        String n = name.replaceAll("\\s*[\\(\\[]" + java.util.regex.Pattern.quote(year) + "[\\)\\]]\\s*$", "").replaceAll("\\s*-\\s*" + java.util.regex.Pattern.quote(year) + "\\s*$", "");
        return n.trim().isEmpty() ? name : n;
    }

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
