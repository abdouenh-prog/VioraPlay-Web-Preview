package com.vioraplay.tv;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.view.View;

/** The home's drawings: a TV with its aerial waves and LIVE, a clapperboard with a film reel, a stack of episodes. */
final class HomeArt extends View {
    static final int LIVE = 0, MOVIES = 1, SERIES = 2;
    /** each section's own colour */
    static final int[] ACC = {0xFFC8F05A, 0xFFF3B552, 0xFFA68BFF};

    private final int kind;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF r = new RectF();

    HomeArt(Context c, int kind) { super(c); this.kind = kind; }

    @Override protected void onDraw(Canvas c) {
        float vw = 120, vh = kind == LIVE ? 110 : 100;
        float s = Math.min(getWidth() / vw, getHeight() / vh);
        c.save();
        c.translate((getWidth() - vw * s) / 2, (getHeight() - vh * s) / 2);
        c.scale(s, s);
        p.setShader(null);
        if (kind == LIVE) tv(c); else if (kind == MOVIES) clap(c); else eps(c);
        c.restore();
    }

    private void stroke(int col, float w) { p.setShader(null); p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(w); p.setStrokeCap(Paint.Cap.ROUND); p.setColor(col); }
    private void fill(int col) { p.setShader(null); p.setStyle(Paint.Style.FILL); p.setColor(col); }
    private void round(float x, float y, float w, float h, float rad) { r.set(x, y, x + w, y + h); }

    private void tv(Canvas c) {
        stroke(0xB39FD85A, 6);
        path.reset(); path.moveTo(40, 22); path.quadTo(60, 0, 80, 22); c.drawPath(path, p);
        stroke(0xFFB8EA6A, 6);
        path.reset(); path.moveTo(48, 30); path.quadTo(60, 18, 72, 30); c.drawPath(path, p);
        fill(0xFFC8F05A); c.drawCircle(60, 38, 5, p);
        stroke(0xFF7FD08A, 7); c.drawLine(42, 96, 36, 108, p); c.drawLine(78, 96, 84, 108, p);
        fill(Color.BLACK); p.setShader(new LinearGradient(10, 0, 110, 0, 0xFFC8F05A, 0xFF7ED98C, Shader.TileMode.CLAMP));
        round(10, 44, 100, 58, 16); c.drawRoundRect(r, 16, 16, p);
        fill(0xFF0D1210); round(18, 51, 84, 44, 10); c.drawRoundRect(r, 10, 10, p);
        fill(0xFFFF5A64); round(24, 56, 24, 10, 5); c.drawRoundRect(r, 5, 5, p);
        fill(Color.WHITE); p.setTextSize(7); p.setTypeface(Typeface.DEFAULT_BOLD); p.setTextAlign(Paint.Align.CENTER);
        c.drawText("LIVE", 36, 63.6f, p);
        fill(0xFFC8F05A); path.reset(); path.moveTo(54, 64); path.lineTo(72, 74); path.lineTo(54, 84); path.close(); c.drawPath(path, p);
    }

    private void clap(Canvas c) {
        stroke(0xFF8A6A35, 5); c.drawCircle(92, 38, 24, p);
        fill(0xFF8A6A35); c.drawCircle(84, 30, 5, p); c.drawCircle(100, 34, 5, p); c.drawCircle(90, 48, 5, p);
        c.save(); c.rotate(-12, 50, 30);
        fill(0xFF2A2016); round(8, 18, 80, 14, 4); c.drawRoundRect(r, 4, 4, p);
        stroke(0xFFF5C04A, 6); p.setStrokeCap(Paint.Cap.BUTT);
        for (int x = 20; x <= 68; x += 16) c.drawLine(x, 18, x + 8, 32, p);
        c.restore();
        fill(Color.BLACK); p.setShader(new LinearGradient(8, 0, 90, 0, 0xFFF7C35A, 0xFFEE9A4E, Shader.TileMode.CLAMP));
        round(8, 40, 82, 52, 10); c.drawRoundRect(r, 10, 10, p);
        fill(0xFFA9743A); round(18, 52, 60, 5, 2.5f); c.drawRoundRect(r, 2.5f, 2.5f, p); round(18, 62, 44, 5, 2.5f); c.drawRoundRect(r, 2.5f, 2.5f, p);
        fill(0xFF5A3A18); path.reset(); path.moveTo(44, 74); path.lineTo(54, 80); path.lineTo(44, 86); path.close(); c.drawPath(path, p);
    }

    private void eps(Canvas c) {
        c.save(); c.rotate(4, 70, 34);
        fill(0x8C6A4FD0); round(30, 8, 78, 52, 10); c.drawRoundRect(r, 10, 10, p);
        c.restore();
        fill(0xBF8A6CF0); round(22, 16, 80, 54, 10); c.drawRoundRect(r, 10, 10, p);
        fill(Color.BLACK); p.setShader(new LinearGradient(12, 0, 96, 0, 0xFFB79CFF, 0xFF8A6CF0, Shader.TileMode.CLAMP));
        round(12, 26, 84, 62, 12); c.drawRoundRect(r, 12, 12, p);
        fill(0xFF2A1D5A); round(74, 32, 16, 9, 4.5f); c.drawRoundRect(r, 4.5f, 4.5f, p);
        fill(Color.WHITE); p.setTextSize(6); p.setTypeface(Typeface.DEFAULT_BOLD); p.setTextAlign(Paint.Align.CENTER); c.drawText("EP", 82, 38.8f, p);
        fill(0xFF2A1D5A); c.drawCircle(54, 56, 14, p);
        fill(Color.WHITE); path.reset(); path.moveTo(50, 49); path.lineTo(61, 56); path.lineTo(50, 63); path.close(); c.drawPath(path, p);
        stroke(0xFF4A37A0, 4); c.drawLine(22, 80, 36, 80, p); c.drawLine(40, 80, 54, 80, p); c.drawLine(58, 80, 72, 80, p);
    }
}
