package cn.jianapp;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;
import android.view.View;

/** Host-only v3 accents and decorative, density-independent brand marks. */
public final class JianV3 {
    public static final int BACKGROUND = 0xfff7faff, SURFACE = 0xffffffff, GROUP = 0xfff1f6fd;
    public static final int TEXT = 0xff1f2a37, MUTED = 0xff64748b, ICON = 0xff334155;
    public static final int DIVIDER = 0xffe5ecf5, OUTLINE = 0xff7b8da7;
    public static final int SELECTION = 0xff2457bd, SELECTION_FILL = 0xffeaf0ff, ON_SELECTION_FILL = 0xff183d96;
    public static final int PROGRESS = 0xff2867b2, PROGRESS_TRACK = 0xffe7f1ff;
    public static final int DOCUMENT_FILL = 0xffe0ebff, DOCUMENT_INK = 0xff28569b;
    public static final int DOWNLOAD_FILL = 0xffddeffb, DOWNLOAD_INK = 0xff286c98;
    public static final int FILES_FILL = 0xfffcefd9, FILES_INK = 0xff946525;
    public static final int VIDEO_FILL = 0xffece5fc, VIDEO_INK = 0xff7252aa;
    public static final int SYSTEM_FILL = 0xffe7ecf3, SYSTEM_INK = 0xff475569;
    public static final int BILI_FILL = 0xfffce3eb, BILI_INK = 0xffa43c65;

    private JianV3() { }

    public static View cube(Context context, int color, boolean document) {
        return new BrandMark(context, color, document, false);
    }

    public static View brand(Context context) {
        return new BrandMark(context, DOCUMENT_INK, false, true);
    }

    private static final class BrandMark extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path face = new Path();
        private final int color;
        private final boolean document;
        private final boolean cluster;

        BrandMark(Context context, int color, boolean document, boolean cluster) {
            super(context);
            this.color = color;
            this.document = document;
            this.cluster = cluster;
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        @Override protected void onDraw(Canvas canvas) {
            float scale = Math.min(getWidth(), getHeight()) / 100f;
            if (scale <= 0) return;
            canvas.save();
            canvas.translate((getWidth() - 100 * scale) / 2, (getHeight() - 100 * scale) / 2);
            canvas.scale(scale, scale);
            paint.setShader(null);
            paint.setColor((color & 0xffffff) | 0x18000000);
            canvas.drawOval(12, 77, 88, 94, paint);
            if (cluster) {
                drawCube(canvas, 5, 36, .57f, 0xff477cdd, false);
                drawCube(canvas, 45, 36, .57f, 0xff8a62ca, false);
                drawCube(canvas, 25, 4, .57f, 0xff4596e3, false);
            } else {
                int hue = switch (color) {
                    case DOCUMENT_INK -> 0xff3d82dd;
                    case DOWNLOAD_INK -> 0xff3ba9bd;
                    case FILES_INK -> 0xffe6a53d;
                    case VIDEO_INK -> 0xff9363d0;
                    default -> color;
                };
                drawCube(canvas, 9, 3, .93f, hue, document);
            }
            canvas.restore();
        }

        private void drawCube(Canvas canvas, float x, float y, float scale, int hue, boolean withDocument) {
            canvas.save();
            canvas.translate(x, y);
            canvas.scale(scale, scale);
            face.reset();
            face.moveTo(4, 27); face.lineTo(44, 42); face.lineTo(44, 91);
            face.quadTo(41, 92, 37, 90); face.lineTo(10, 76); face.quadTo(4, 73, 4, 67); face.close();
            fill(canvas, tint(hue, .35f), hue, 10, 38, 41, 86);
            face.reset();
            face.moveTo(44, 42); face.lineTo(84, 27); face.lineTo(84, 67);
            face.quadTo(84, 73, 78, 76); face.lineTo(51, 90); face.quadTo(47, 92, 44, 91); face.close();
            fill(canvas, tint(hue, .19f), hue, 83, 36, 47, 84);
            face.reset();
            face.moveTo(8, 22); face.lineTo(38, 5); face.quadTo(44, 2, 50, 5);
            face.lineTo(80, 22); face.quadTo(88, 27, 80, 33); face.lineTo(50, 49);
            face.quadTo(44, 52, 38, 49); face.lineTo(8, 33); face.quadTo(0, 27, 8, 22); face.close();
            fill(canvas, tint(hue, .85f), tint(hue, .50f), 15, 7, 60, 51);
            if (withDocument) {
                paint.setColor(0xfff5faff);
                face.reset();
                face.moveTo(12, 40); face.lineTo(26, 47); face.lineTo(37, 59);
                face.lineTo(37, 78); face.quadTo(37, 83, 32, 80); face.lineTo(13, 70);
                face.quadTo(10, 68, 10, 64); face.lineTo(10, 44); face.quadTo(10, 39, 12, 40); face.close();
                canvas.drawPath(face, paint);
                paint.setColor(hue);
                paint.setStrokeCap(Paint.Cap.ROUND);
                paint.setStrokeWidth(2.3f);
                canvas.drawLine(15, 52, 30, 60, paint);
                canvas.drawLine(15, 58, 30, 66, paint);
                canvas.drawLine(15, 64, 24, 69, paint);
            }
            canvas.restore();
        }

        private void fill(Canvas canvas, int near, int far, int x1, int y1, int x2, int y2) {
            paint.setAlpha(255);
            paint.setShader(new LinearGradient(x1, y1, x2, y2, near, far, Shader.TileMode.CLAMP));
            canvas.drawPath(face, paint);
            paint.setShader(null);
        }

        private static int tint(int color, float white) {
            return Color.rgb(Math.round(Color.red(color) + (255 - Color.red(color)) * white),
                    Math.round(Color.green(color) + (255 - Color.green(color)) * white),
                    Math.round(Color.blue(color) + (255 - Color.blue(color)) * white));
        }
    }
}
