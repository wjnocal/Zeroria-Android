// SPDX-License-Identifier: AGPL-3.0-only
package com.wjnocal.novelreader.ui;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.widget.ImageView;

import androidx.annotation.NonNull;
import androidx.core.graphics.ColorUtils;

import com.wjnocal.novelreader.ShelfArt;

/** Local illustrations for books without artwork. Titles are drawn by the shelf's TextView. */
public final class BookJacket extends Drawable {
    public static final int MIXED = 0, LANDSCAPE = 1, MINIMAL = 2, CLASSIC = 3, GRADIENT = 4;
    private static final int[][] PALETTES = {
            {0xfff6ebdc, 0xffd96346, 0xff283951},
            {0xffdfede2, 0xff3b8a80, 0xff133f45},
            {0xfff4e4e4, 0xffc56f87, 0xff573953},
            {0xffe7e9f6, 0xff788ac8, 0xff303962},
            {0xfff2e9c8, 0xffdf9c38, 0xff475339},
            {0xffe1eef2, 0xff61a0be, 0xff213e5d}
    };

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final int[] palette;
    private final int art, seed;
    private final Shader gradient;
    private int alpha = 255;

    /** Real cover requests always replace this drawable when decoding completes. */
    public static int display(ImageView image, String title, int choice) {
        int hash = title == null ? 0 : title.hashCode();
        hash ^= hash >>> 16;
        hash *= 0x45d9f3b;
        int seed = (hash ^ (hash >>> 16)) & Integer.MAX_VALUE;
        int mode = choice == MIXED ? 1 + seed % 4 : choice;
        if (mode == LANDSCAPE) {
            image.setImageBitmap(ShelfArt.jacket(image.getContext(), title));
            return ShelfArt.jacketInk(title);
        }
        BookJacket art = new BookJacket(mode, seed / 4);
        image.setImageDrawable(art);
        return mode == CLASSIC ? 0xfffff5d9 : art.palette[2];
    }

    private BookJacket(int style, int value) {
        art = style;
        seed = value;
        palette = PALETTES[value % PALETTES.length];
        gradient = art == GRADIENT ? new LinearGradient(18, 36, 74, 147,
                new int[]{palette[0], palette[1], palette[2]},
                new float[]{0, .63f, 1}, Shader.TileMode.CLAMP) : null;
    }

    @Override public void draw(@NonNull Canvas canvas) {
        Rect bounds = getBounds();
        if (bounds.isEmpty()) return;
        canvas.save();
        canvas.translate(bounds.left, bounds.top);
        canvas.scale(bounds.width() / 100f, bounds.height() / 140f);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(art == CLASSIC ? palette[2] : palette[0]);
        paint.setAlpha(alpha);
        paint.setShader(gradient);
        canvas.drawRect(0, 0, 100, 140, paint);
        paint.setShader(null);
        if (art == CLASSIC) binding(canvas);
        else if (art == GRADIENT) tide(canvas);
        else print(canvas);
        canvas.restore();
    }

    private void color(int color, int opacity) {
        paint.setColor(color);
        paint.setAlpha(alpha * opacity / 255);
    }

    private void print(Canvas canvas) {
        float x = 30 + seed % 40;
        color(palette[1], 255);
        canvas.drawCircle(x, 78, 16 + seed % 9, paint);
        color(palette[2], 245);
        path.rewind();
        path.moveTo(0, 140);
        path.lineTo(0, 119);
        path.lineTo(36, 83);
        path.lineTo(92, 140);
        path.close();
        canvas.drawPath(path, paint);
        color(palette[1], 205);
        path.rewind();
        path.moveTo(5, 140);
        path.lineTo(78, 75);
        path.lineTo(100, 100);
        path.lineTo(100, 140);
        path.close();
        canvas.drawPath(path, paint);
        color(palette[0], 185);
        paint.setStrokeWidth(.6f);
        for (int i = 0; i < 7; i++) canvas.drawLine(44 + i * 6, 140, 100, 90 + i * 5, paint);
        color(palette[2], 200);
        canvas.drawRect(41, 48, 59, 48.8f, paint);
    }

    private void binding(Canvas canvas) {
        color(0xffffdf9b, 166);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(.65f);
        canvas.drawRect(5, 5, 95, 135, paint);
        canvas.drawRect(7, 7, 93, 133, paint);
        float cx = 34 + seed % 30;
        canvas.drawCircle(cx, 84, 21, paint);
        for (int i = 0; i < 6; i++) {
            path.rewind();
            path.moveTo(7, 106 + i * 4);
            path.cubicTo(28, 70 + i * 7, 63, 133 - i * 8, 93, 85 + i * 6);
            canvas.drawPath(path, paint);
        }
        paint.setStyle(Paint.Style.FILL);
        color(0xffdb6148, 245);
        canvas.drawRoundRect(73, 112, 84, 125, 1, 1, paint);
        color(0xffffefc8, 227);
        canvas.drawRect(76, 115, 77, 122, paint);
        canvas.drawRect(79, 115, 81, 120, paint);
    }

    private void tide(Canvas canvas) {
        float x = 16 + seed % 68;
        color(0xffffffff, 145);
        canvas.drawCircle(x, 80, 13, paint);
        for (int i = 0; i < 5; i++) {
            path.rewind();
            path.moveTo(0, 81 + i * 11);
            path.cubicTo(36, 110 + i * 9, 61, 59 + i * 8, 100, 87 + i * 8);
            path.lineTo(100, 140);
            path.lineTo(0, 140);
            path.close();
            color(ColorUtils.blendARGB(palette[2], palette[0], .06f * i), 111);
            canvas.drawPath(path, paint);
        }
    }

    @Override public void setAlpha(int value) { alpha = value; invalidateSelf(); }
    @Override public void setColorFilter(ColorFilter value) { paint.setColorFilter(value); invalidateSelf(); }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
