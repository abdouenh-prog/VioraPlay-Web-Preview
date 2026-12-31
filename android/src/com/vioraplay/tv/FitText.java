package com.vioraplay.tv;

import android.content.Context;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;
import android.util.TypedValue;
import android.widget.TextView;

/** A name under a poster: on at most two lines, and shown whole. A long name gets smaller letters
 *  (down to 62% of its size) rather than being cut; only a name too long even then ends with "…". */
final class FitText extends TextView {
    private final float base;
    private int lastW = -1, lastH = -1;
    private CharSequence lastT;

    FitText(Context c, float sizePx) {
        super(c);
        base = sizePx;
        setTextSize(TypedValue.COMPLEX_UNIT_PX, sizePx);
        setMaxLines(2);
        setEllipsize(TextUtils.TruncateAt.END);
        setIncludeFontPadding(false);
    }

    @Override protected void onMeasure(int w, int h) {
        super.onMeasure(w, h);
        int tw = getMeasuredWidth() - getPaddingLeft() - getPaddingRight();
        int th = MeasureSpec.getMode(h) == MeasureSpec.UNSPECIFIED ? Integer.MAX_VALUE : getMeasuredHeight() - getPaddingTop() - getPaddingBottom();
        if (tw <= 0) return;
        CharSequence t = getText();
        if (tw == lastW && th == lastH && TextUtils.equals(t, lastT)) return;
        lastW = tw; lastH = th; lastT = t;
        float sz = base, min = base * 0.62f;
        TextPaint p = new TextPaint(getPaint());
        while (true) {
            p.setTextSize(sz);
            StaticLayout l = new StaticLayout(t, p, tw, Layout.Alignment.ALIGN_NORMAL, getLineSpacingMultiplier(), getLineSpacingExtra(), false);
            if ((l.getLineCount() <= 2 && l.getHeight() <= th) || sz <= min) break;
            sz = Math.max(min, sz - base * 0.06f);
        }
        if (Math.abs(getTextSize() - sz) > 0.1f) {
            setTextSize(TypedValue.COMPLEX_UNIT_PX, sz);
            super.onMeasure(w, h);
        }
    }
}
