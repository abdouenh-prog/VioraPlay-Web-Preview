package com.vioraplay.tv;

/** What MainActivity asks of a home screen: the TV one or the phone one. */
interface HomeUi {
    void update(String json);
    void focusMain();
    /** one section: 0 faded, 1 loading (pct), 2 loaded; line: "Tap to load", "Loading… 40%" or its count */
    void part(int i, int st, int pct, String line);
}
