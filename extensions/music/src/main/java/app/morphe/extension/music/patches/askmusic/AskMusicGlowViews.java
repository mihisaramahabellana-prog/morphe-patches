package app.morphe.extension.music.patches.askmusic;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.SweepGradient;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.animation.LinearInterpolator;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.widget.AppCompatTextView;

public final class AskMusicGlowViews {

    private AskMusicGlowViews() {}

    // -------------------------------------------------------------------------
    // Aura Glow Sheet Background (#0B0A10 + Drifting Purple/Pink Orbs)
    // -------------------------------------------------------------------------
    public static final class AuraGlowBackgroundDrawable extends Drawable {
        private final Paint basePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint orbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path clipPath = new Path();
        private final float radiusPx;
        private final ValueAnimator animator;
        private float phase = 0f;

        public AuraGlowBackgroundDrawable(Context context, int topRadiusDp) {
            this.radiusPx = dp(context, topRadiusDp);
            basePaint.setColor(Color.parseColor("#0B0A10"));
            borderPaint.setStyle(Paint.Style.STROKE);
            borderPaint.setStrokeWidth(dp(context, 1));
            borderPaint.setColor(Color.parseColor("#447C3AED"));

            animator = ValueAnimator.ofFloat(0f, 1f);
            animator.setDuration(7000L);
            animator.setRepeatCount(ValueAnimator.INFINITE);
            animator.setRepeatMode(ValueAnimator.REVERSE);
            animator.setInterpolator(new LinearInterpolator());
            animator.addUpdateListener(a -> {
                phase = (float) a.getAnimatedValue();
                invalidateSelf();
            });
            animator.start();
        }

        public void stop() {
            if (animator.isRunning()) animator.cancel();
        }

        @Override
        public void draw(@NonNull Canvas canvas) {
            Rect b = getBounds();
            if (b.isEmpty()) return;
            float w = b.width();
            float h = b.height();

            clipPath.reset();
            float[] radii = {radiusPx, radiusPx, radiusPx, radiusPx, 0f, 0f, 0f, 0f};
            clipPath.addRoundRect(new RectF(b), radii, Path.Direction.CW);

            int save = canvas.save();
            canvas.clipPath(clipPath);
            canvas.drawRect(b, basePaint);

            // Top-left deep purple drifting orb
            float cx1 = w * (0.18f + 0.16f * phase);
            float cy1 = h * (0.14f + 0.08f * (float) Math.sin(phase * Math.PI));
            float r1 = Math.max(w, h) * 0.55f;
            orbPaint.setShader(new RadialGradient(cx1, cy1, r1,
                    new int[]{Color.parseColor("#405B21B6"), Color.parseColor("#247C3AED"), Color.TRANSPARENT},
                    new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP));
            canvas.drawCircle(cx1, cy1, r1, orbPaint);

            // Bottom-right vibrant pink drifting orb
            float cx2 = w * (0.84f - 0.18f * phase);
            float cy2 = h * (0.78f - 0.10f * (float) Math.cos(phase * Math.PI));
            float r2 = Math.max(w, h) * 0.52f;
            orbPaint.setShader(new RadialGradient(cx2, cy2, r2,
                    new int[]{Color.parseColor("#38DB2777"), Color.parseColor("#20F472B6"), Color.TRANSPARENT},
                    new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP));
            canvas.drawCircle(cx2, cy2, r2, orbPaint);

            canvas.restoreToCount(save);
            canvas.drawPath(clipPath, borderPaint);
        }

        @Override public void setAlpha(int alpha) { basePaint.setAlpha(alpha); }
        @Override public void setColorFilter(@Nullable ColorFilter cf) {}
        @Override public int getOpacity() { return PixelFormat.OPAQUE; }
    }

    // -------------------------------------------------------------------------
    // Swirling SweepGradient Input Pill
    // -------------------------------------------------------------------------
    public static final class GlowingPillDrawable extends Drawable {
        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Matrix shaderMatrix = new Matrix();
        private final float radiusPx;
        private final ValueAnimator animator;
        private SweepGradient sweepGradient;
        private float angle = 0f;
        private int lastW = -1, lastH = -1;

        private static final int[] RING_COLORS = {
                Color.parseColor("#9333EA"),
                Color.parseColor("#EC4899"),
                Color.parseColor("#C084FC"),
                Color.parseColor("#DB2777"),
                Color.parseColor("#9333EA")
        };

        public GlowingPillDrawable(Context context, int radiusDp) {
            this.radiusPx = dp(context, radiusDp);
            fillPaint.setColor(Color.parseColor("#181622"));
            strokePaint.setStyle(Paint.Style.STROKE);
            strokePaint.setStrokeWidth(dp(context, 1.6f));

            animator = ValueAnimator.ofFloat(0f, 360f);
            animator.setDuration(4200L);
            animator.setRepeatCount(ValueAnimator.INFINITE);
            animator.setInterpolator(new LinearInterpolator());
            animator.addUpdateListener(a -> {
                angle = (float) a.getAnimatedValue();
                invalidateSelf();
            });
            animator.start();
        }

        public void stop() {
            if (animator.isRunning()) animator.cancel();
        }

        @Override
        public void draw(@NonNull Canvas canvas) {
            Rect b = getBounds();
            if (b.isEmpty()) return;
            float inset = strokePaint.getStrokeWidth() / 2f;
            RectF rect = new RectF(b.left + inset, b.top + inset, b.right - inset, b.bottom - inset);
            canvas.drawRoundRect(rect, radiusPx, radiusPx, fillPaint);

            if (b.width() != lastW || b.height() != lastH || sweepGradient == null) {
                lastW = b.width();
                lastH = b.height();
                sweepGradient = new SweepGradient(b.exactCenterX(), b.exactCenterY(), RING_COLORS, null);
            }
            shaderMatrix.setRotate(angle, b.exactCenterX(), b.exactCenterY());
            sweepGradient.setLocalMatrix(shaderMatrix);
            strokePaint.setShader(sweepGradient);
            canvas.drawRoundRect(rect, radiusPx, radiusPx, strokePaint);
        }

        @Override public void setAlpha(int alpha) {}
        @Override public void setColorFilter(@Nullable ColorFilter cf) {}
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    // -------------------------------------------------------------------------
    // Orbiting Stars Thinking View (2400ms loop)
    // -------------------------------------------------------------------------
    public static final class GeminiThinkingView extends View {
        private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint starPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path starPath = new Path();
        private final ValueAnimator animator;
        private float progress = 0f;

        public GeminiThinkingView(Context context) {
            super(context);
            animator = ValueAnimator.ofFloat(0f, 1f);
            animator.setDuration(2400L);
            animator.setRepeatCount(ValueAnimator.INFINITE);
            animator.setInterpolator(new LinearInterpolator());
            animator.addUpdateListener(a -> {
                progress = (float) a.getAnimatedValue();
                invalidate();
            });
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            if (!animator.isRunning()) animator.start();
        }

        @Override
        protected void onDetachedFromWindow() {
            if (animator.isRunning()) animator.cancel();
            super.onDetachedFromWindow();
        }

        @Override
        protected void onDraw(@NonNull Canvas canvas) {
            float w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            float cx = w / 2f, cy = h / 2f;
            float baseR = Math.min(w, h) * 0.44f;

            float pulse = 0.85f + 0.15f * (float) Math.sin(progress * Math.PI * 2.0);
            glowPaint.setShader(new RadialGradient(cx, cy, baseR * pulse,
                    new int[]{Color.parseColor("#66EC4899"), Color.parseColor("#339333EA"), Color.TRANSPARENT},
                    new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
            canvas.drawCircle(cx, cy, baseR * pulse, glowPaint);

            // Central rotating 4-point star
            starPaint.setShader(new LinearGradient(
                    cx - baseR * 0.4f, cy - baseR * 0.4f, cx + baseR * 0.4f, cy + baseR * 0.4f,
                    Color.parseColor("#C084FC"), Color.parseColor("#F472B6"), Shader.TileMode.CLAMP));
            int save = canvas.save();
            canvas.rotate(progress * 360f, cx, cy);
            buildFourPointStar(starPath, cx, cy, baseR * 0.44f * pulse);
            canvas.drawPath(starPath, starPaint);
            canvas.restoreToCount(save);

            // 3 orbiting twinkling mini-stars
            starPaint.setShader(null);
            for (int i = 0; i < 3; i++) {
                double angle = progress * Math.PI * 2.0 + (i * Math.PI * 2.0 / 3.0);
                float orbitR = baseR * 0.68f;
                float sx = cx + (float) Math.cos(angle) * orbitR;
                float sy = cy + (float) Math.sin(angle) * orbitR;
                float twinkle = 0.5f + 0.5f * (float) Math.sin((progress * 2.0 + i * 0.7) * Math.PI * 2.0);
                starPaint.setColor(i % 2 == 0 ? Color.parseColor("#F5D0FE") : Color.parseColor("#F472B6"));
                starPaint.setAlpha((int) (130 + 125 * twinkle));
                buildFourPointStar(starPath, sx, sy, baseR * 0.16f * (0.65f + 0.35f * twinkle));
                canvas.drawPath(starPath, starPaint);
            }
        }
    }

    // -------------------------------------------------------------------------
    // Hero Title: "It's Morphing Time!" with Animated Shimmer
    // -------------------------------------------------------------------------
    public static final class MorphingGlowTitleView extends AppCompatTextView {
        private final ValueAnimator animator;
        private float shift = 0f;

        public MorphingGlowTitleView(Context context) {
            super(context);
            setText("It's Morphing Time!");
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 28);
            setTypeface(Typeface.SERIF, Typeface.BOLD);
            setGravity(Gravity.CENTER);
            setTextColor(Color.WHITE);
            setShadowLayer(dp(context, 10), 0f, 0f, Color.parseColor("#88EC4899"));

            animator = ValueAnimator.ofFloat(0f, 1f);
            animator.setDuration(3200L);
            animator.setRepeatCount(ValueAnimator.INFINITE);
            animator.setInterpolator(new LinearInterpolator());
            animator.addUpdateListener(a -> {
                shift = (float) a.getAnimatedValue();
                updateShader();
            });
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            if (!animator.isRunning()) animator.start();
        }

        @Override
        protected void onDetachedFromWindow() {
            if (animator.isRunning()) animator.cancel();
            super.onDetachedFromWindow();
        }

        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            updateShader();
        }

        private void updateShader() {
            float w = getWidth();
            if (w <= 0) return;
            float offset = -w + (2f * w * shift);
            getPaint().setShader(new LinearGradient(
                    offset, 0, offset + w, 0,
                    new int[]{
                            Color.parseColor("#C084FC"),
                            Color.parseColor("#F472B6"),
                            Color.WHITE,
                            Color.parseColor("#A855F7")
                    },
                    new float[]{0f, 0.35f, 0.55f, 1f},
                    Shader.TileMode.MIRROR));
            invalidate();
        }
    }

    // -------------------------------------------------------------------------
    // Crisp Custom Vector Drawables (Zero Emoji / Zero XML dependency)
    // -------------------------------------------------------------------------

    public static final class SparkleDrawable extends Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();

        public SparkleDrawable(int color) {
            paint.setColor(color);
            paint.setStyle(Paint.Style.FILL);
        }

        @Override
        public void draw(@NonNull Canvas canvas) {
            Rect b = getBounds();
            if (b.isEmpty()) return;
            float w = b.width(), h = b.height();
            float s = Math.min(w, h);
            buildFourPointStar(path, b.left + w * 0.45f, b.top + h * 0.52f, s * 0.36f);
            canvas.drawPath(path, paint);
            buildFourPointStar(path, b.left + w * 0.78f, b.top + h * 0.24f, s * 0.14f);
            canvas.drawPath(path, paint);
        }

        @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); }
        @Override public void setColorFilter(@Nullable ColorFilter cf) { paint.setColorFilter(cf); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    public static final class HamburgerDrawable extends Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        public HamburgerDrawable(Context context) {
            paint.setColor(Color.WHITE);
            paint.setStrokeWidth(dp(context, 2f));
            paint.setStrokeCap(Paint.Cap.ROUND);
        }

        @Override
        public void draw(@NonNull Canvas canvas) {
            Rect b = getBounds();
            float l = b.left + b.width() * 0.18f;
            float r = b.left + b.width() * 0.82f;
            float cy = b.exactCenterY();
            float gap = b.height() * 0.24f;
            canvas.drawLine(l, cy - gap, r, cy - gap, paint);
            canvas.drawLine(l, cy, r * 0.88f, cy, paint);
            canvas.drawLine(l, cy + gap, r, cy + gap, paint);
        }

        @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); }
        @Override public void setColorFilter(@Nullable ColorFilter cf) { paint.setColorFilter(cf); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    public static final class GalleryIconDrawable extends Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path mountain = new Path();
        private final float strokePx;

        public GalleryIconDrawable(Context context) {
            this.strokePx = dp(context, 1.8f);
            paint.setColor(Color.parseColor("#C4B5FD"));
            paint.setStrokeWidth(strokePx);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
        }

        @Override
        public void draw(@NonNull Canvas canvas) {
            Rect b = getBounds();
            float pad = b.width() * 0.16f;
            RectF box = new RectF(b.left + pad, b.top + pad, b.right - pad, b.bottom - pad);
            paint.setStyle(Paint.Style.STROKE);
            canvas.drawRoundRect(box, pad * 0.55f, pad * 0.55f, paint);

            mountain.reset();
            mountain.moveTo(box.left + box.width() * 0.12f, box.bottom - box.height() * 0.16f);
            mountain.lineTo(box.left + box.width() * 0.40f, box.top + box.height() * 0.48f);
            mountain.lineTo(box.left + box.width() * 0.60f, box.top + box.height() * 0.66f);
            mountain.lineTo(box.left + box.width() * 0.78f, box.top + box.height() * 0.42f);
            mountain.lineTo(box.right - box.width() * 0.10f, box.bottom - box.height() * 0.16f);
            canvas.drawPath(mountain, paint);

            paint.setStyle(Paint.Style.FILL);
            canvas.drawCircle(box.left + box.width() * 0.30f, box.top + box.height() * 0.30f,
                    box.width() * 0.08f, paint);
        }

        @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); }
        @Override public void setColorFilter(@Nullable ColorFilter cf) { paint.setColorFilter(cf); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    public static final class MicIconDrawable extends Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final boolean active;

        public MicIconDrawable(Context context, boolean active) {
            this.active = active;
            paint.setColor(active ? Color.parseColor("#EC4899") : Color.parseColor("#C4B5FD"));
            paint.setStrokeWidth(dp(context, 1.9f));
            paint.setStrokeCap(Paint.Cap.ROUND);
        }

        @Override
        public void draw(@NonNull Canvas canvas) {
            Rect b = getBounds();
            float w = b.width(), h = b.height();
            float cx = b.exactCenterX();

            float capW = w * 0.28f;
            float capTop = b.top + h * 0.16f;
            float capBottom = b.top + h * 0.56f;
            paint.setStyle(active ? Paint.Style.FILL : Paint.Style.STROKE);
            canvas.drawRoundRect(cx - capW / 2f, capTop, cx + capW / 2f, capBottom, capW / 2f, capW / 2f, paint);

            paint.setStyle(Paint.Style.STROKE);
            float arcR = w * 0.26f;
            RectF arcRect = new RectF(cx - arcR, b.top + h * 0.32f, cx + arcR, b.top + h * 0.68f);
            canvas.drawArc(arcRect, 0, 180, false, paint);
            canvas.drawLine(cx, b.top + h * 0.68f, cx, b.top + h * 0.84f, paint);
            canvas.drawLine(cx - w * 0.14f, b.top + h * 0.84f, cx + w * 0.14f, b.top + h * 0.84f, paint);
        }

        @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); }
        @Override public void setColorFilter(@Nullable ColorFilter cf) { paint.setColorFilter(cf); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    private static void buildFourPointStar(Path path, float cx, float cy, float r) {
        path.reset();
        float c = r * 0.22f;
        path.moveTo(cx, cy - r);
        path.quadTo(cx + c, cy - c, cx + r, cy);
        path.quadTo(cx + c, cy + c, cx, cy + r);
        path.quadTo(cx - c, cy + c, cx - r, cy);
        path.quadTo(cx - c, cy - c, cx, cy - r);
        path.close();
    }

    private static float dp(Context context, float value) {
        return value * context.getResources().getDisplayMetrics().density;
    }
}
