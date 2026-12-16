package com.autonavi.portable;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;

import java.lang.ref.WeakReference;
import java.util.List;

/** Non-interactive inset owned by the foreground guidance page, never an Android system overlay. */
public final class RoadLaneView extends View implements Runnable, View.OnLayoutChangeListener {
    private static final String TAG = "RoadLaneView";
    private static final int STALE_MS = 8000;
    private static WeakReference<RoadLaneView> active = new WeakReference<>(null);
    private final WeakReference<Object> owner;
    private final ViewGroup host;
    private final LaneModel lanes;
    private final EmulatorReplay replay;
    private double lane = Double.NaN, previousLane = Double.NaN;
    private int lastNumber;
    private String title = "推荐车道";
    private String recommendation;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF panel = new RectF(0, 0, 600, 284);
    private final Shader asphalt = gradient(0xff253c50, 0xff3a5267);
    private final Shader guide = gradient(0xff177a77, 0xff00b887);
    private long updated = SystemClock.uptimeMillis();
    private int remaining = -1;
    private long pathId;
    private float from, target;

    private static Shader gradient(int top, int bottom) {
        return new LinearGradient(0, 72, 0, 284, top, bottom, Shader.TileMode.CLAMP);
    }

    private RoadLaneView(Object presenter, ViewGroup host, LaneModel model) {
        super(host.getContext());
        owner = new WeakReference<>(presenter);
        this.host = host;
        lanes = model;
        replay = EmulatorReplay.open(host.getContext());
        recommendation = model.label;
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    public static void show(Object presenter, View root, List<?> back, List<?> front, boolean preview) {
        if (Looper.myLooper() != Looper.getMainLooper()) return;
        RoadLaneView previous = active.get();
        if (previous != null) previous.remove();
        Log.d(TAG, root == null ? "no host" : "host=" + root.getClass().getSimpleName() +
                " " + root.getWidth() + "x" + root.getHeight() + " shown=" + root.isShown() +
                " attached=" + root.isAttachedToWindow());
        if (!(root instanceof ViewGroup) || !root.isShown() || !root.isAttachedToWindow()) return;
        LaneModel model = LaneModel.read(back, front);
        if (model == null) {
            Log.d(TAG, "unsupported directions");
            return;
        }
        RoadLaneView view = new RoadLaneView(presenter, (ViewGroup) root, model);
        if (!view.place()) return;
        active = new WeakReference<>(view);
        if (preview) view.setVisibility(INVISIBLE);
        if (view.replay != null && !preview) view.sampleLane(view.updated);
        view.host.getOverlay().add(view);
        view.host.addOnLayoutChangeListener(view);
        view.postDelayed(view, STALE_MS);
    }

    public static void pause(Object presenter) {
        RoadLaneView view = active.get();
        if (view != null && view.owner.get() == presenter && Looper.myLooper() == Looper.getMainLooper()) {
            view.setVisibility(INVISIBLE);
        }
    }

    public static void hide(Object presenter) {
        RoadLaneView view = active.get();
        if (view == null || view.owner.get() != presenter) return;
        if (Looper.myLooper() == Looper.getMainLooper()) view.remove();
        else view.post(view::remove);
    }

    public static boolean hasGuidance(Object presenter) {
        RoadLaneView view = active.get();
        return view != null && view.owner.get() == presenter;
    }

    /** Move the markings only between two measured navigation distances. */
    public static void progress(Object presenter, int metres, long pathId, boolean preview) {
        RoadLaneView view = active.get();
        if (view == null || view.owner.get() != presenter || Looper.myLooper() != Looper.getMainLooper()) return;
        if (metres <= 0 || (view.remaining != -1 && view.pathId != pathId)) {
            view.remove();
            return;
        }
        view.setVisibility(preview ? INVISIBLE : VISIBLE);
        view.pathId = pathId;
        int delta = view.remaining - metres;
        long now = SystemClock.uptimeMillis();
        if (view.replay != null) view.sampleLane(now);
        view.from = view.offset(now) % 24;
        view.target = view.from + (delta > 0 && delta < 80 ? delta : 0);
        view.remaining = metres;
        view.updated = now;
        view.invalidate();
    }

    private void sampleLane(long now) {
        previousLane = currentLane(now);
        lane = replay.sample(lanes.count());
        if (Double.isNaN(previousLane)) previousLane = lane;
        int number = LaneProjection.number(lane);
        if (Double.isNaN(lane)) {
            title = "推荐车道";
            recommendation = lanes.label;
        } else {
            title = number == 0 ? "模拟定位 · 变道中" : "模拟定位 · 左起第 " + number + " 道";
            recommendation = "推荐 " + lanes.label;
        }
    }

    private double currentLane(long now) {
        return previousLane + (lane - previousLane) * Math.min(1, (now - updated) / 650.0);
    }

    private float offset(long now) {
        return from + (target - from) * Math.min(1, (now - updated) / 1000f);
    }

    // Leave the original turn card, toll notice, map marker and bottom controls clear.
    private boolean place() {
        int w = host.getWidth(), h = host.getHeight();
        if (w < h * 1.35f || h < 320) return false;
        int width = Math.min(Math.round(.3125f * w), Math.round(.59f * h));
        int x = Math.round(.0195f * w), bottom = Math.round(.80f * h);
        layout(x, bottom - Math.round(width * 284f / 600), x + width, bottom);
        return true;
    }

    @Override public void onLayoutChange(View v, int l, int t, int r, int b,
                                         int oldL, int oldT, int oldR, int oldB) {
        if (!place()) remove();
    }

    @Override public void run() {
        long delay = updated + STALE_MS - SystemClock.uptimeMillis();
        if (delay <= 0 || !host.isShown()) remove();
        else postDelayed(this, delay);
    }

    private void remove() {
        if (active.get() != this) return;
        active.clear();
        removeCallbacks(this);
        host.removeOnLayoutChangeListener(this);
        host.getOverlay().remove(this);
        if (drawn) Log.i(TAG, "hidden");
    }

    private boolean drawn;
    @Override protected void onDraw(Canvas c) {
        if (!drawn) {
            Log.i(TAG, "shown lanes=" + lanes.count() + " recommended=" + lanes.recommended);
            drawn = true;
        }
        int number = LaneProjection.number(lane);
        if (number != lastNumber && number > 0) {
            Log.i(TAG, "replay lane=" + number + " count=" + lanes.count());
        }
        lastNumber = number;
        c.save();
        c.scale(getWidth() / 600f, getHeight() / 284f);
        path.reset();
        path.addRoundRect(panel, 18, 18, Path.Direction.CW);
        c.clipPath(path);
        c.drawColor(0xff14212e);
        paint.setStyle(Paint.Style.FILL);
        paint.setTextSize(Double.isNaN(lane) ? 30 : 26);
        paint.setFakeBoldText(true);
        paint.setColor(Color.WHITE);
        c.drawText(title, 24, 47, paint);
        paint.setColor(0xff56f3c0);
        paint.setTextAlign(Paint.Align.RIGHT);
        c.drawText(recommendation, 576, 47, paint);
        paint.setTextAlign(Paint.Align.LEFT);
        paint.setFakeBoldText(false);

        long now = SystemClock.uptimeMillis();
        float phase = offset(now) / 24;
        float near = Math.min(272, lanes.count() * 68), far = near * .37f;
        int n = lanes.count();
        for (int i = 0; i < n; i++) {
            float l = -1 + 2f * i / n, r = -1 + 2f * (i + 1) / n;
            path.rewind();
            path.moveTo(300 + far * l, 72);
            path.lineTo(300 + far * r, 72);
            path.lineTo(300 + near * r, 284);
            path.lineTo(300 + near * l, 284);
            path.close();
            paint.setShader(lanes.selected[i] ? guide : asphalt);
            c.drawPath(path, paint);
        }
        paint.setShader(null);
        paint.setStrokeCap(Paint.Cap.BUTT);
        for (int i = 0; i <= n; i++) {
            float pos = -1 + 2f * i / n;
            paint.setColor(0xffd7edf5);
            if (i == 0 || i == n) {
                paint.setStrokeWidth(4);
                c.drawLine(300 + pos * far, 72, 300 + pos * near, 284, paint);
            } else {
                for (int j = -2; j < 6; j++) {
                    float t = (j + phase) / 5;
                    float a = Math.max(0, t), b = Math.min(1, t + .105f);
                    if (a >= b) continue;
                    a *= a;
                    b *= b;
                    paint.setStrokeWidth(1.5f + 2.5f * a);
                    c.drawLine(300 + pos * (far + (near - far) * a), 72 + 212 * a,
                               300 + pos * (far + (near - far) * b), 72 + 212 * b, paint);
                }
            }
        }
        for (int i = 0; i < n; i++) {
            float center = -1 + (2f * i + 1) / n;
            c.save();
            float arrowY = Double.isNaN(lane) ? 201 : 142;
            c.translate(300 + center * (far + (arrowY - 72) / 212 * (near - far)), arrowY);
            c.skew(center * (near - far) / 212, 0);
            c.scale(Math.min(1, near * 2 / n / 116f), 1);
            if (!Double.isNaN(lane)) c.scale(.78f, .68f);
            // A shared turn lane retains the other permitted turn in a muted colour.
            if (lanes.selected[i] && lanes.available[i] != lanes.directions[i]) {
                paint.setColor(0xff417778);
                arrow(c, lanes.available[i]);
            }
            paint.setColor(lanes.selected[i] ? Color.WHITE : 0xff92a7b7);
            arrow(c, lanes.directions[i]);
            c.restore();
        }
        if (!Double.isNaN(lane)) {
            float pos = -1 + (2 * (float) currentLane(now) - 1) / n;
            car(c, 300 + pos * (far + .78f * (near - far)));
        }
        c.restore();
        if (now - updated < 1000 && (from != target ||
                (!Double.isNaN(lane) && previousLane != lane))) postInvalidateDelayed(66);
    }

    private void car(Canvas c, float x) {
        c.save();
        c.translate(x, 236);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0x55101d2b);
        c.drawRoundRect(-30, -39, 30, 41, 18, 18, paint);
        paint.setColor(0xff101f33);
        c.drawRoundRect(-26, -39, 26, 37, 14, 14, paint);
        paint.setColor(0xfff2f8ff);
        c.drawRoundRect(-23, -36, 23, 34, 12, 12, paint);
        paint.setColor(0xff163557);
        c.drawRoundRect(-20, -24, 20, 23, 9, 9, paint);
        paint.setColor(0xff4f93ff);
        c.drawRoundRect(-16, -12, 16, 15, 6, 6, paint);
        paint.setColor(0xffe03e43);
        c.drawRoundRect(-21, 24, -7, 31, 3, 3, paint);
        c.drawRoundRect(7, 24, 21, 31, 3, 3, paint);
        c.restore();
    }

    private void arrow(Canvas c, int mask) {
        if (mask == 0) return;
        paint.setStrokeWidth(8);
        paint.setStrokeCap(Paint.Cap.ROUND);
        c.drawLine(0, 40, 0, 0, paint);
        if ((mask & LaneModel.STRAIGHT) != 0) {
            c.drawLine(0, 0, 0, -39, paint);
            head(c, 0, -49, 0);
        }
        for (int s = -1; s <= 1; s += 2) {
            if ((mask & (s < 0 ? LaneModel.LEFT : LaneModel.RIGHT)) != 0) {
                c.drawLine(0, 0, 24 * s, -21, paint);
                head(c, 35 * s, -31, 49 * s);
            }
            if ((mask & (s < 0 ? LaneModel.U_LEFT : LaneModel.U_RIGHT)) != 0) {
                paint.setStyle(Paint.Style.STROKE);
                path.rewind();
                path.moveTo(0, 0);
                path.lineTo(0, -16);
                path.cubicTo(0, -42, 31 * s, -42, 31 * s, -16);
                c.drawPath(path, paint);
                paint.setStyle(Paint.Style.FILL);
                head(c, 31 * s, 0, 180);
            }
        }
    }

    private void head(Canvas c, float x, float y, float angle) {
        c.save();
        c.translate(x, y);
        c.rotate(angle);
        path.rewind();
        path.moveTo(0, 0);
        path.lineTo(-16, 24);
        path.lineTo(16, 24);
        path.close();
        c.drawPath(path, paint);
        c.restore();
    }
}
