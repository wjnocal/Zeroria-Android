package com.wjnocal.novelreader.ui;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.View;
import android.view.animation.PathInterpolator;
import android.widget.TextView;

import com.wjnocal.novelreader.Ink;

/** Transient paper above the live destination text and below the reader chrome. */
public final class PageCurlView extends View {
    private static final PathInterpolator TURN = new PathInterpolator(.32f, .04f, .23f, 1f);
    private static final PathInterpolator RELEASE = new PathInterpolator(.16f, .52f, .24f, 1f);
    private final Paint face = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    private final Paint shade = new Paint();
    private final Paint edge = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Canvas buffer = new Canvas();
    private final Path rim = new Path();
    private final Rect bounds = new Rect();
    private final Matrix transform = new Matrix();
    private final LinearGradient cast = gradient(
            new int[]{0x60000000, 0x35000000, 0x12000000, 0x00000000},
            new float[]{0, .19f, .55f, 1});
    private final LinearGradient roll = gradient(
            new int[]{0x00000000, 0x54000000, 0x26000000, 0x00ffffff,
                    0x60ffffff, 0x10ffffff, 0x11000000, 0x00000000},
            new float[]{0, .012f, .055f, .13f, .23f, .40f, .62f, 1});

    private PageCurlMesh mesh;
    private Bitmap front, reverse;
    private Bitmap feather;
    private TextView facingPage;
    private ColorMatrixColorFilter showThrough;
    private ValueAnimator animator;
    private int paper;
    private float progress, bias;
    private boolean spread, forward, dark;
    private final Runnable trim = this::release;

    public PageCurlView(Context context, AttributeSet attrs) {
        super(context, attrs);
        edge.setStyle(Paint.Style.STROKE);
        edge.setStrokeJoin(Paint.Join.ROUND);
        edge.setStrokeCap(Paint.Cap.ROUND);
    }

    private static LinearGradient gradient(int[] colors, float[] stops) {
        return new LinearGradient(0, 0, 1, 0, colors, stops, Shader.TileMode.CLAMP);
    }

    boolean begin(TextView source, TextView target, int background, boolean twoColumns,
                  boolean toNext, float tilt) {
        int w = getWidth(), h = getHeight();
        if (w == 0 || h == 0 || source.getLayout() == null || !Ink.motionEnabled(getContext())) {
            return false;
        }
        removeCallbacks(trim);
        forward = toNext;
        spread = twoColumns;
        progress = 0;
        bias = tilt;
        bounds.set(0, 0, w, h);
        // Only the turning sheet needs a texture. Cap the combined surfaces on
        // high-density tablets and reuse them throughout a reading sequence.
        long budget = Math.min(16L << 20, Runtime.getRuntime().maxMemory() / 10);
        double scale = Math.min(1, Math.sqrt(budget / ((spread ? 6d : 4d) * w * h)));
        int bw = Math.max(2, (int) (w * scale) & ~1);
        int bh = Math.max(1, (int) (h * scale));
        try {
            if (mesh == null) mesh = new PageCurlMesh();
            if (feather == null) {
                feather = Bitmap.createBitmap(2, 64, Bitmap.Config.ARGB_8888);
                for (int row = 0; row < 64; row++) {
                    float t = 1 - row / 63f;
                    int alpha = Math.round(79 * t * t * t) << 24;
                    feather.setPixel(0, row, alpha);
                    feather.setPixel(1, row, alpha);
                }
            }
            if (front == null || front.getWidth() != bw || front.getHeight() != bh) {
                front = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888);
                reverse = null;
            }
            if (!spread) reverse = null;
            else if (reverse == null) reverse = Bitmap.createBitmap(bw / 2, bh, Bitmap.Config.ARGB_8888);
            if (paper != background || showThrough == null) {
                paper = background;
                dark = Color.green(paper) < 120;
                float ink = dark ? .07f : .11f;
                float tint = 1 - ink;
                float light = dark ? 8 : -4;
                showThrough = new ColorMatrixColorFilter(new float[]{
                        ink, 0, 0, 0, Color.red(paper) * tint + light,
                        0, ink, 0, 0, Color.green(paper) * tint + light,
                        0, 0, ink, 0, Color.blue(paper) * tint + light,
                        0, 0, 0, 1, 0});
            }
            capture(source, front, false);
        } catch (OutOfMemoryError noTexture) {
            // A constrained device can still turn the page without a texture.
            release();
            return false;
        }
        facingPage = spread ? target : null;
        setVisibility(VISIBLE);
        invalidate();
        return true;
    }

    private void capture(TextView text, Bitmap bitmap, boolean mirror) {
        bitmap.eraseColor(paper);
        buffer.setBitmap(bitmap);
        try {
            buffer.scale(front.getWidth() / (float) getWidth(), front.getHeight() / (float) getHeight());
            if (mirror) {
                buffer.translate(forward ? getWidth() * .5f : getWidth(), 0);
                buffer.scale(-1, 1);
            }
            text.draw(buffer);
        } finally {
            buffer.setBitmap(null);
        }
    }

    boolean active() {
        return getVisibility() == VISIBLE && front != null;
    }

    /** Finish a released turn once, without committing a curl still under the finger. */
    void finishSettling() {
        if (animator != null) animator.end();
    }

    void drag(float distance, float tilt) {
        float travel = spread ? getWidth() : 2f * getWidth();
        progress = Math.max(0, Math.min(1, distance / travel));
        bias = tilt;
        invalidate();
    }

    void settle(boolean complete, boolean dragged, Runnable finish) {
        float end = complete ? 1 : 0;
        if (!active() || end == progress || !Ink.motionEnabled(getContext())) {
            finish.run();
            return;
        }
        animator = ValueAnimator.ofFloat(progress, end);
        animator.setDuration(dragged ? Math.round(115 + 255 * Math.abs(end - progress))
                : spread ? 480 : 435);
        animator.setInterpolator(dragged ? RELEASE : TURN);
        animator.addUpdateListener(value -> {
            progress = (float) value.getAnimatedValue();
            invalidate();
        });
        animator.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                animator = null;
                finish.run();
            }
        });
        animator.start();
    }

    void clear() {
        if (animator != null) {
            animator.removeAllListeners();
            animator.removeAllUpdateListeners();
            animator.cancel();
            animator = null;
        }
        facingPage = null;
        setVisibility(INVISIBLE);
        removeCallbacks(trim);
        if (front != null) postDelayed(trim, 5000);
    }

    void release() {
        front = reverse = feather = null;
        mesh = null;
        clear();
    }

    @Override protected void onDetachedFromWindow() {
        release();
        super.onDetachedFromWindow();
    }

    @Override protected void onDraw(Canvas canvas) {
        if (front == null || progress >= 1) return;
        if (progress <= 0 || bounds.width() != getWidth() || bounds.height() != getHeight()) {
            canvas.drawBitmap(front, null, bounds, face);
            return;
        }
        if (facingPage != null) {
            // In a spread the underside is the next left (or previous right)
            // column. Pre-mirror once so it reads normally as the sheet lands.
            if (facingPage.getLayout() == null || facingPage.isLayoutRequested()) {
                canvas.drawBitmap(front, null, bounds, face);
                postInvalidateOnAnimation();
                return;
            }
            capture(facingPage, reverse, true);
            facingPage = null;
        }
        mesh.update(getWidth(), getHeight(), spread, forward, progress, bias);
        float opacity = Math.min(1, mesh.radius / (getResources().getDisplayMetrics().density * 10));
        band(canvas, cast, mesh.radius * 1.75f, opacity);
        canvas.drawBitmapMesh(front, PageCurlMesh.COLUMNS, PageCurlMesh.ROWS, mesh.front,
                0, null, 0, face);
        rim.rewind();
        if (mesh.edgeSize >= 4) {
            rim.moveTo(mesh.edge[0], mesh.edge[1]);
            for (int i = 2; i < mesh.edgeSize; i += 2) rim.lineTo(mesh.edge[i], mesh.edge[i + 1]);
            face.setAlpha(Math.round(255 * opacity));
            canvas.drawBitmapMesh(feather, mesh.edgeSize / 2 - 1, 1, mesh.shadow, 0, null, 0, face);
            face.setAlpha(255);
        }
        if (!spread) face.setColorFilter(showThrough);
        canvas.drawBitmapMesh(spread ? reverse : front, mesh.backColumns, PageCurlMesh.ROWS,
                mesh.back, 0, null, 0, face);
        face.setColorFilter(null);
        int clip = canvas.save();
        canvas.clipPath(rim);
        band(canvas, roll, -mesh.radius * 2.34f, opacity * (dark ? .36f : 1f));
        canvas.restoreToCount(clip);
        edge.setColor(Color.WHITE);
        edge.setAlpha(Math.round((dark ? 38 : 165) * opacity));
        edge.setStrokeWidth(Math.max(1, getResources().getDisplayMetrics().density * .55f));
        canvas.drawPath(rim, edge);
    }

    private void band(Canvas canvas, LinearGradient gradient, float length, float opacity) {
        if (Math.abs(length) < .5f) return;
        transform.setSinCos(mesh.normalY, mesh.normalX);
        transform.preScale(length, length);
        transform.postTranslate(mesh.crestX, mesh.crestY);
        gradient.setLocalMatrix(transform);
        shade.setShader(gradient);
        shade.setAlpha(Math.round(255 * opacity));
        canvas.drawRect(0, 0, getWidth(), getHeight(), shade);
    }
}
