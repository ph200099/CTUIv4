package vn.custom.sysui;

import android.graphics.*;
import android.graphics.drawable.Drawable;

class Glass extends Drawable {
    private final float r, w;
    private final int fill, rim;
    private final Paint p = new Paint(1);
    Glass(float radius, int fill, int rim, float width) { r = radius; this.fill = fill; this.rim = rim; w = width; }
    private static int white(int a) { return (a << 24) | 0xFFFFFF; }
    @Override public void draw(Canvas c) {
        RectF b = new RectF(getBounds());
        b.inset(w / 2, w / 2);
        p.setStyle(Paint.Style.FILL);
        p.setShader(new LinearGradient(0, b.top, 0, b.bottom, white(fill + 28), white(fill), Shader.TileMode.CLAMP));
        c.drawRoundRect(b, r, r, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(w);
        p.setShader(new LinearGradient(b.left, b.top, b.right, b.bottom,
                new int[]{white(rim), white(10), white(10), white(rim / 2)}, new float[]{0, .35f, .65f, 1}, Shader.TileMode.CLAMP));
        c.drawRoundRect(b, r, r, p);
    }
    @Override public void getOutline(Outline o) { o.setRoundRect(getBounds(), Math.min(r, getBounds().height() / 2f)); }
    @Override public void setAlpha(int a) { p.setAlpha(a); }
    @Override public void setColorFilter(ColorFilter f) { p.setColorFilter(f); }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
