package com.projectx.iris.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;

/** Line icons drawn in code on a 24 unit grid: nothing to scale, no image files. */
final class Icon extends View {
    private final String name;
    private int color;
    private final int size;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

    Icon(Context c, String name, int color, int dp) {
        super(c);
        this.name = name; this.color = color;
        size = Math.round(dp * c.getResources().getDisplayMetrics().density);
    }
    void color(int c) { if (c != color) { color = c; invalidate(); } }
    @Override protected void onMeasure(int w, int h) { setMeasuredDimension(resolveSize(size, w), resolveSize(size, h)); }
    @Override protected void onDraw(Canvas c) { draw(c, name, getWidth() / 2f, getHeight() / 2f, size, color, p); }

    static void draw(Canvas c, String n, float cx, float cy, float size, int color, Paint p) {
        float u = size / 24;
        p.setColor(color); p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(1.9f * u);
        p.setStrokeCap(Paint.Cap.ROUND); p.setStrokeJoin(Paint.Join.ROUND);
        c.save();
        c.translate(cx - 12 * u, cy - 12 * u);
        c.scale(u, u);
        p.setStrokeWidth(1.9f);
        Path q = new Path();
        switch (n) {
            case "chat":
                q.moveTo(4, 5); q.lineTo(20, 5); q.lineTo(20, 16); q.lineTo(11, 16); q.lineTo(6.5f, 20); q.lineTo(6.5f, 16); q.lineTo(4, 16); q.close();
                q.moveTo(8, 9); q.lineTo(16, 9); q.moveTo(8, 12.3f); q.lineTo(13, 12.3f);
                break;
            case "beacon":
                c.drawCircle(12, 11, 2.1f, p);
                q.moveTo(12, 13.5f); q.lineTo(12, 21);
                q.moveTo(7.9f, 15.1f); q.cubicTo(5.6f, 12.8f, 5.6f, 9.2f, 7.9f, 6.9f);
                q.moveTo(16.1f, 15.1f); q.cubicTo(18.4f, 12.8f, 18.4f, 9.2f, 16.1f, 6.9f);
                q.moveTo(5, 18); q.cubicTo(1.2f, 14.2f, 1.2f, 7.8f, 5, 4);
                q.moveTo(19, 18); q.cubicTo(22.8f, 14.2f, 22.8f, 7.8f, 19, 4);
                break;
            case "map":
                q.moveTo(3, 6); q.lineTo(9, 4); q.lineTo(15, 6); q.lineTo(21, 4); q.lineTo(21, 18); q.lineTo(15, 20); q.lineTo(9, 18); q.lineTo(3, 20); q.close();
                q.moveTo(9, 4); q.lineTo(9, 18); q.moveTo(15, 6); q.lineTo(15, 20);
                break;
            case "settings":
                q.moveTo(4, 7); q.lineTo(11, 7); q.moveTo(17, 7); q.lineTo(20, 7); q.moveTo(4, 17); q.lineTo(7, 17); q.moveTo(13, 17); q.lineTo(20, 17);
                c.drawCircle(14, 7, 2.8f, p); c.drawCircle(10, 17, 2.8f, p);
                break;
            case "mic":
                q.moveTo(9, 7); q.cubicTo(9, 3, 15, 3, 15, 7); q.lineTo(15, 11.5f); q.cubicTo(15, 15.5f, 9, 15.5f, 9, 11.5f); q.close();
                q.moveTo(5.5f, 11.5f); q.cubicTo(5.5f, 20, 18.5f, 20, 18.5f, 11.5f);
                q.moveTo(12, 17.9f); q.lineTo(12, 21); q.moveTo(8.5f, 21); q.lineTo(15.5f, 21);
                break;
            case "plus": q.moveTo(12, 5); q.lineTo(12, 19); q.moveTo(5, 12); q.lineTo(19, 12); break;
            case "minus": q.moveTo(5, 12); q.lineTo(19, 12); break;
            case "target": c.drawCircle(12, 12, 5.5f, p); c.drawCircle(12, 12, 1, p); q.moveTo(12, 2.5f); q.lineTo(12, 6); q.moveTo(12, 18); q.lineTo(12, 21.5f); q.moveTo(2.5f, 12); q.lineTo(6, 12); q.moveTo(18, 12); q.lineTo(21.5f, 12); break;
            case "fit": q.moveTo(4, 9); q.lineTo(4, 4); q.lineTo(9, 4); q.moveTo(15, 4); q.lineTo(20, 4); q.lineTo(20, 9); q.moveTo(20, 15); q.lineTo(20, 20); q.lineTo(15, 20); q.moveTo(9, 20); q.lineTo(4, 20); q.lineTo(4, 15); c.drawCircle(9.5f, 10, 1, p); c.drawCircle(14.5f, 14, 1, p); break;
            case "layers": q.moveTo(12, 3.5f); q.lineTo(21, 8.5f); q.lineTo(12, 13.5f); q.lineTo(3, 8.5f); q.close(); q.moveTo(3, 13); q.lineTo(12, 18); q.lineTo(21, 13); break;
            case "download": q.moveTo(12, 4); q.lineTo(12, 14.5f); q.moveTo(7.5f, 10.5f); q.lineTo(12, 15); q.lineTo(16.5f, 10.5f); q.moveTo(4.5f, 16); q.lineTo(4.5f, 20); q.lineTo(19.5f, 20); q.lineTo(19.5f, 16); break;
            case "send": q.moveTo(4, 12); q.lineTo(3.5f, 4.5f); q.lineTo(21, 12); q.lineTo(3.5f, 19.5f); q.close(); q.moveTo(4, 12); q.lineTo(12, 12); break;
            case "back": q.moveTo(14.5f, 5); q.lineTo(7.5f, 12); q.lineTo(14.5f, 19); break;
            case "close": q.moveTo(6, 6); q.lineTo(18, 18); q.moveTo(18, 6); q.lineTo(6, 18); break;
            case "check": q.moveTo(5, 12.5f); q.lineTo(10, 17.5f); q.lineTo(19, 7); break;
            case "flag": q.moveTo(6, 21); q.lineTo(6, 4); q.lineTo(18, 4); q.lineTo(15, 8.5f); q.lineTo(18, 13); q.lineTo(6, 13); break;
            default:
        }
        c.drawPath(q, p);
        c.restore();
        p.setStyle(Paint.Style.FILL);
    }
}
