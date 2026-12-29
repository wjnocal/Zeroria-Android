package com.wjnocal.novelreader;

import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.net.Uri;
import android.os.Bundle;
import android.view.MotionEvent;
import android.view.View;
import android.view.Window;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import com.wjnocal.novelreader.ui.ReaderActions;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;

public class AvatarCropActivity extends AppCompatActivity {
    public static final String EXTRA_SOURCE_URI = "sourceUri";
    public static final String EXTRA_CROPPED_URI = "croppedUri";
    private static final int OUTPUT_SIZE = 512;

    private CropAvatarView cropView;

    public static Intent createIntent(Context context, Uri sourceUri) {
        Intent intent = new Intent(context, AvatarCropActivity.class);
        intent.putExtra(EXTRA_SOURCE_URI, sourceUri);
        return intent;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        requestWindowFeature(Window.FEATURE_NO_TITLE);

        Uri sourceUri = getIntent().getParcelableExtra(EXTRA_SOURCE_URI);
        Bitmap bitmap = loadBitmap(sourceUri);
        if (bitmap == null) {
            Toast.makeText(this, "图片读取失败", Toast.LENGTH_SHORT).show();
            finish();
            return;
        }

        Ink.bars(this);
        LinearLayout root = Ink.column(this);
        Ink.safe(root);
        root.setBackgroundColor(Ink.PAPER);

        TextView hint = Ink.text(this, "拖动调整位置，双指缩放头像", 15, Ink.TEXT, false);
        hint.setGravity(android.view.Gravity.CENTER);
        Ink.pad(hint, 16, 14, 16, 14);
        root.addView(hint);

        // Let the crop view measure the unobstructed area, including in landscape.
        cropView = new CropAvatarView(this);
        cropView.setBitmap(bitmap);
        root.addView(cropView, new LinearLayout.LayoutParams(-1, 0, 1f));

        LinearLayout actions = Ink.actionRow(
                Ink.action(this, "取消", false, v -> finish()),
                Ink.action(this, "使用头像", true, v -> saveCroppedAvatar()));
        Ink.pad(actions, 18, 14, 18, 14);
        root.addView(TabletLayout.center(actions, TabletLayout.FORM_WIDTH), new LinearLayout.LayoutParams(-1, -2));
        setContentView(root);
    }

    private Bitmap loadBitmap(Uri uri) {
        if (uri == null) {
            return null;
        }
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            try (InputStream stream = getContentResolver().openInputStream(uri)) {
                BitmapFactory.decodeStream(stream, null, bounds);
            }
            int sampleSize = 1;
            int maxSide = Math.max(bounds.outWidth, bounds.outHeight);
            while (maxSide / sampleSize > 2048) {
                sampleSize *= 2;
            }
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inSampleSize = sampleSize;
            options.inPreferredConfig = Bitmap.Config.ARGB_8888;
            try (InputStream stream = getContentResolver().openInputStream(uri)) {
                return BitmapFactory.decodeStream(stream, null, options);
            }
        } catch (Exception ignored) {
            return null;
        }
    }

    private void saveCroppedAvatar() {
        Bitmap cropped = cropView.exportCroppedBitmap(OUTPUT_SIZE);
        if (cropped == null) {
            Toast.makeText(this, "头像裁剪失败", Toast.LENGTH_SHORT).show();
            return;
        }
        File dir = new File(getFilesDir(), "avatars");
        if (!dir.exists() && !dir.mkdirs()) {
            Toast.makeText(this, "头像保存失败", Toast.LENGTH_SHORT).show();
            return;
        }
        File output = new File(dir, "current_avatar.png");
        try (FileOutputStream stream = new FileOutputStream(output)) {
            cropped.compress(Bitmap.CompressFormat.PNG, 100, stream);
            Intent data = new Intent();
            data.putExtra(EXTRA_CROPPED_URI, Uri.fromFile(output));
            setResult(RESULT_OK, data);
            finish();
        } catch (Exception e) {
            Toast.makeText(this, "头像保存失败", Toast.LENGTH_SHORT).show();
        }
    }

    static final class CropAvatarView extends View {
        private final Paint imagePaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final Paint shadePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF cropRect = new RectF();
        private final Path overlay = new Path();
        private Bitmap bitmap;
        private float scale = 1f;
        private float minScale = 1f;
        private float offsetX;
        private float offsetY;
        private float lastX;
        private float lastY;
        private float lastDistance;
        private boolean dragging;
        private boolean pinching;
        private boolean tap;
        private final int touchSlop;
        private float downX, downY;

        CropAvatarView(Context context) {
            super(context);
            touchSlop = android.view.ViewConfiguration.get(context).getScaledTouchSlop();
            setContentDescription(context.getString(R.string.accessible_avatar_crop));
            ReaderActions.click(this, R.string.accessible_avatar_controls, this::showAdjustments);
            shadePaint.setColor(0x99000000);
            strokePaint.setStyle(Paint.Style.STROKE);
            strokePaint.setStrokeWidth(dp(context, 2));
            strokePaint.setColor(Color.WHITE);
        }

        void setBitmap(Bitmap bitmap) {
            this.bitmap = bitmap;
            resetImage();
            invalidate();
        }

        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            if (w <= 0 || h <= 0) return;
            dragging = pinching = tap = false;
            float size = Math.min(w, h) * 0.72f;
            float left = (w - size) / 2f;
            float top = (h - size) / 2f;
            boolean preserve = bitmap != null && !cropRect.isEmpty();
            if (preserve) {
                // Keep the same source pixels under the circle across rotation and window resizing.
                float ratio = size / cropRect.width();
                offsetX = left + (offsetX - cropRect.left) * ratio;
                offsetY = top + (offsetY - cropRect.top) * ratio;
                scale *= ratio;
                minScale *= ratio;
            }
            cropRect.set(left, top, left + size, top + size);
            if (preserve) clampImage();
            else resetImage();
            overlay.rewind();
            overlay.setFillType(Path.FillType.EVEN_ODD);
            overlay.addRect(0, 0, w, h, Path.Direction.CW);
            overlay.addCircle(cropRect.centerX(), cropRect.centerY(), size / 2f, Path.Direction.CW);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            canvas.drawColor(0xFF111111);
            if (bitmap != null) {
                canvas.save();
                canvas.translate(offsetX, offsetY);
                canvas.scale(scale, scale);
                canvas.drawBitmap(bitmap, 0, 0, imagePaint);
                canvas.restore();
            }

            canvas.drawPath(overlay, shadePaint);
            canvas.drawCircle(cropRect.centerX(), cropRect.centerY(), cropRect.width() / 2f, strokePaint);
        }

        private void showAdjustments() {
            Context context = getContext();
            String[] labels = {
                    context.getString(R.string.accessible_avatar_zoom_in),
                    context.getString(R.string.accessible_avatar_zoom_out),
                    context.getString(R.string.accessible_avatar_left),
                    context.getString(R.string.accessible_avatar_right),
                    context.getString(R.string.accessible_avatar_up),
                    context.getString(R.string.accessible_avatar_down),
                    context.getString(R.string.accessible_avatar_center)
            };
            Ink.alert(context).setTitle(R.string.accessible_avatar_controls)
                    .setItems(labels, (d, i) -> adjust(i)).show();
        }

        private void adjust(int action) {
            float step = cropRect.width() / 16f;
            switch (action) {
                case 0:
                case 1:
                    zoomAt(action == 0 ? 1.2f : 1f / 1.2f, cropRect.centerX(), cropRect.centerY());
                    break;
                case 2: offsetX -= step; break;
                case 3: offsetX += step; break;
                case 4: offsetY -= step; break;
                case 5: offsetY += step; break;
                case 6: resetImage(); break;
            }
            clampImage();
            invalidate();
        }

        private void zoomAt(float zoom, float focusX, float focusY) {
            float newScale = clamp(scale * zoom, minScale, minScale * 4f);
            float factor = newScale / scale;
            offsetX = focusX - (focusX - offsetX) * factor;
            offsetY = focusY - (focusY - offsetY) * factor;
            scale = newScale;
        }

        @Override public boolean performClick() {
            return bitmap != null && !cropRect.isEmpty() && super.performClick();
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            if (bitmap == null) {
                return false;
            }
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    tap = true;
                    downX = event.getX();
                    downY = event.getY();
                    dragging = true;
                    pinching = false;
                    lastX = event.getX();
                    lastY = event.getY();
                    return true;
                case MotionEvent.ACTION_POINTER_DOWN:
                    tap = false;
                    if (event.getPointerCount() >= 2) {
                        pinching = true;
                        dragging = false;
                        lastDistance = pointerDistance(event);
                    }
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (Math.abs(event.getX() - downX) > touchSlop || Math.abs(event.getY() - downY) > touchSlop)
                        tap = false;
                    if (pinching && event.getPointerCount() >= 2) {
                        float distance = pointerDistance(event);
                        if (lastDistance > 0f) {
                            float focusX = (event.getX(0) + event.getX(1)) / 2f;
                            float focusY = (event.getY(0) + event.getY(1)) / 2f;
                            zoomAt(distance / lastDistance, focusX, focusY);
                            clampImage();
                            invalidate();
                        }
                        lastDistance = distance;
                    } else if (dragging && !tap) {
                        offsetX += event.getX() - lastX;
                        offsetY += event.getY() - lastY;
                        lastX = event.getX();
                        lastY = event.getY();
                        clampImage();
                        invalidate();
                    }
                    return true;
                case MotionEvent.ACTION_POINTER_UP:
                    pinching = false;
                    dragging = true;
                    int index = event.getActionIndex() == 0 ? 1 : 0;
                    if (index < event.getPointerCount()) {
                        lastX = event.getX(index);
                        lastY = event.getY(index);
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    if (tap && event.getActionMasked() == MotionEvent.ACTION_UP
                            && Math.abs(event.getX() - downX) <= touchSlop
                            && Math.abs(event.getY() - downY) <= touchSlop
                            && event.getEventTime() - event.getDownTime() < android.view.ViewConfiguration.getLongPressTimeout())
                        performClick();
                    tap = false;
                    dragging = false;
                    pinching = false;
                    return true;
                default:
                    return true;
            }
        }

        Bitmap exportCroppedBitmap(int outputSize) {
            if (bitmap == null || cropRect.isEmpty()) {
                return null;
            }
            Bitmap output = Bitmap.createBitmap(outputSize, outputSize, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(output);
            Path clip = new Path();
            float radius = outputSize / 2f;
            clip.addCircle(radius, radius, radius, Path.Direction.CW);
            canvas.clipPath(clip);
            float outputScale = outputSize / cropRect.width();
            canvas.translate((offsetX - cropRect.left) * outputScale, (offsetY - cropRect.top) * outputScale);
            canvas.scale(scale * outputScale, scale * outputScale);
            canvas.drawBitmap(bitmap, 0, 0, imagePaint);
            return output;
        }

        private void resetImage() {
            if (bitmap == null || cropRect.isEmpty()) {
                return;
            }
            minScale = Math.max(cropRect.width() / bitmap.getWidth(), cropRect.height() / bitmap.getHeight());
            scale = minScale;
            offsetX = cropRect.centerX() - bitmap.getWidth() * scale / 2f;
            offsetY = cropRect.centerY() - bitmap.getHeight() * scale / 2f;
            clampImage();
        }

        private void clampImage() {
            if (bitmap == null || cropRect.isEmpty()) {
                return;
            }
            float imageWidth = bitmap.getWidth() * scale;
            float imageHeight = bitmap.getHeight() * scale;
            if (imageWidth <= cropRect.width()) {
                offsetX = cropRect.centerX() - imageWidth / 2f;
            } else {
                offsetX = Math.min(cropRect.left, Math.max(cropRect.right - imageWidth, offsetX));
            }
            if (imageHeight <= cropRect.height()) {
                offsetY = cropRect.centerY() - imageHeight / 2f;
            } else {
                offsetY = Math.min(cropRect.top, Math.max(cropRect.bottom - imageHeight, offsetY));
            }
        }

        private float pointerDistance(MotionEvent event) {
            float dx = event.getX(0) - event.getX(1);
            float dy = event.getY(0) - event.getY(1);
            return (float) Math.sqrt(dx * dx + dy * dy);
        }

        private float clamp(float value, float min, float max) {
            return Math.max(min, Math.min(max, value));
        }

        private int dp(Context context, int value) {
            return (int) (value * context.getResources().getDisplayMetrics().density + 0.5f);
        }
    }
}
