package com.vioraplay.tv;

/** What MainActivity asks of a home screen: the TV one or the phone one. */
interface HomeUi {
    void update(String json);
    void focusMain();
}
