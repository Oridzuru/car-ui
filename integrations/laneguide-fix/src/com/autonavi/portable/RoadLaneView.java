package com.autonavi.portable;

import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;

import java.lang.ref.WeakReference;
import java.util.List;

/** 仅附着在导航页面上的非交互引导卡。 */
public final class RoadLaneView extends View implements Runnable, View.OnLayoutChangeListener {
    private static final String TAG = "RoadLaneView";
    private static final int STALE_MS = 8000;
    private static WeakReference<RoadLaneView> active = new WeakReference<>(null);
    private final WeakReference<Object> owner;
    private final ViewGroup host;
    private final LaneModel lanes;
    private final EmulatorReplay replay;
    private double lane = Double.NaN, previousLane = Double.NaN;
    private static final int CHANGE_MS = 650;
    private static final float HORIZON = 72, DEPTH = 284 - HORIZON;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
    private final Path clip = new Path(), road = new Path(), selected = new Path();
    private final Path[] mainArrows, otherArrows;
    private final float near, far;
    private final Shader panel = vertical(0, 284, 0xff203754, 0xff12273f, 0xff0c1a30, 0xff091526);
    private final Shader rim = vertical(0, 58, 0x75cff0ff, 0x00b9dbff);
    private final Shader asphalt = vertical(72, 284, 0xff1a324d, 0xff314c69, 0xff455e79);
    private final Shader guide = vertical(72, 284, 0xff104b59, 0xff008374, 0xff00b38c);
    private final Shader mist = vertical(64, 136, 0xff172c46, 0xff172c46, 0xf0172c46, 0x98172c46, 0x43172c46, 0x11172c46, 0x00172c46);
    private final Shader horizon = new RadialGradient(300, 76, 262, 0x383681c5, 0x003681c5, Shader.TileMode.CLAMP);
    private final Shader arrowLight = vertical(-50, 48, 0xffffffff, 0xffedfffa);
    private final String shownLog;
    private final Header guidance, changing;
    private final Header[] replayHeaders;
    private final Vehicle vehicle;
    private long updated = SystemClock.uptimeMillis(), changeStart;
    private int remaining = -1;
    private long pathId;
    private float from, target;
    private final Runnable nextFrame = this::invalidate;
    private boolean drawn;
    private int lastNumber;

    private static Shader vertical(float top, float bottom, int... colors) {
        return new LinearGradient(0, top, 0, bottom, colors, null, Shader.TileMode.CLAMP);
    }

    private RoadLaneView(Object presenter, ViewGroup host, LaneModel model) {
        super(host.getContext());
        owner = new WeakReference<>(presenter);
        this.host = host;
        lanes = model;
        replay = EmulatorReplay.open(host.getContext());
        int n = lanes.count();
        shownLog = "shown lanes=" + n + " recommended=" + lanes.recommended;
        text.setFakeBoldText(true);
        guidance = new Header("推荐车道", lanes.label, 28, 26);
        // 普通车机不构建车模、模拟标签及其着色器。
        if (replay == null) {
            vehicle = null;
            changing = null;
            replayHeaders = null;
        } else {
            vehicle = new Vehicle();
            String label = lanes.label.startsWith("推荐") ? lanes.label : "推荐 " + lanes.label;
            changing = new Header("模拟定位 · 变道中", label, 24, 23);
            replayHeaders = new Header[n + 1];
            replayHeaders[0] = changing;
            for (int i = 1; i <= n; i++) {
                replayHeaders[i] = new Header("模拟定位 · 左起第 " + i + " 道", label, 24, 23);
                replayHeaders[i].log = "replay lane=" + i + " count=" + n;
            }
        }
        clip.addRoundRect(new RectF(0, 0, 600, 284), 18, 18, Path.Direction.CW);
        near = Math.min(280, n * 82);
        far = near * .43f;
        strip(road, -1, 1);
        mainArrows = new Path[n];
        otherArrows = new Path[n];
        for (int i = 0; i < n; i++) {
            if (lanes.selected[i]) strip(selected, boundary(i), boundary(i+1));
            if (lanes.special[i] >= LaneModel.SPECIAL_BUS) {
                mainArrows[i] = specialMark(lanes.special[i]);
                continue;
            }
            mainArrows[i] = arrow(lanes.directions[i], lanes.available[i]);
            otherArrows[i] = arrow(lanes.available[i] & ~lanes.directions[i], lanes.available[i]);
            if (lanes.special[i] == LaneModel.LEFT_IN) {
                // 整组右移给收窄线留出空间，回钩下方才开始内折。
                float shift = lanes.available[i] == LaneModel.STRAIGHT ? 10 : 30;
                Path mark = mainArrows[i];
                mark.offset(shift, 0);
                if (otherArrows[i] != null) otherArrows[i].offset(shift, 0);
                mark.moveTo(-39, -46);
                mark.lineTo(-33, -46);
                mark.lineTo(-33, 9);
                mark.lineTo(-21, 28);
                mark.lineTo(-21, 46);
                mark.lineTo(-27, 46);
                mark.lineTo(-27, 30);
                mark.lineTo(-39, 11);
                mark.close();
            }
        }
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    // 同一组回调只测量一次。两侧均留内边距，长文案按可用宽度等比缩小。
    private final class Header {
        final String title, label;
        String log;
        final float titleSize, labelSize, titleEnd, labelStart, titleY, labelY;

        Header(String title, String label, float left, float right) {
            this.title = title;
            this.label = label;
            text.setTextSize(left);
            float a = text.measureText(title);
            text.setTextSize(right);
            float b = text.measureText(label);
            float scale = Math.min(1, 476 / (a + b));
            titleSize = left * scale;
            labelSize = right * scale;
            titleEnd = 58 + a * scale;
            labelStart = 550 - b * scale;
            text.setTextSize(titleSize);
            titleY = 37 - (text.ascent() + text.descent()) / 2;
            text.setTextSize(labelSize);
            labelY = 37 - (text.ascent() + text.descent()) / 2;
        }

        void draw(Canvas c) {
            paint.setColor(0x283e86d6);
            c.drawRoundRect(18, 13, titleEnd, 61, 24, 24, paint);
            paint.setColor(0x2e0ddbae);
            c.drawRoundRect(labelStart, 13, 582, 61, 24, 24, paint);
            text.setTextSize(titleSize);
            text.setColor(0xfff2f9ff);
            c.drawText(title, 38, titleY, text);
            text.setTextSize(labelSize);
            text.setColor(0xff68ffcf);
            c.drawText(label, labelStart + 16, labelY, text);
        }
    }

    public static void show(Object presenter, View root, List<?> back, List<?> front, boolean preview) {
        show(presenter, root, back, front, null, preview);
    }

    public static void show(Object presenter, View root, List<?> back, List<?> front,
                            List<?> laneTypes, boolean preview) {
        if (Looper.myLooper() != Looper.getMainLooper()) return;
        RoadLaneView previous = active.get();
        LaneModel model = root instanceof ViewGroup && root.isShown() && root.isAttachedToWindow()
                ? LaneModel.read(back, front, laneTypes) : null;
        if (previous != null) {
            if (model != null && previous.owner.get() == presenter && previous.host == root
                    && previous.lanes.sameTopology(model)) {
                previous.updated = SystemClock.uptimeMillis();
                previous.setVisibility(preview ? INVISIBLE : VISIBLE);
                previous.removeCallbacks(previous);
                previous.postDelayed(previous, STALE_MS);
                if (preview) previous.removeCallbacks(previous.nextFrame);
                else if (previous.replay != null) {
                    previous.sampleLane(previous.updated);
                    previous.invalidate();
                }
                return;
            }
            previous.remove();
        }
        if (model == null) return;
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
            view.removeCallbacks(view.nextFrame);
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

    /** 普通引导仅更新生命周期，回放才根据距离移动标线。 */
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
        double lastLane = view.lane;
        if (view.replay != null) view.sampleLane(now);
        if (Double.isNaN(view.lane)) {
            view.from = view.target = 0;
            if (!Double.isNaN(lastLane)) view.removeCallbacks(view.nextFrame);
        } else {
            view.from = view.offset(now) % 24;
            view.target = view.from + (delta > 0 && delta < 80 ? delta : 0);
        }
        view.remaining = metres;
        view.updated = now;
        if (!preview && (view.target != view.from || Double.compare(lastLane, view.lane) != 0)) {
            view.invalidate();
        }
    }

    private void sampleLane(long now) {
        double next = replay.sample(lanes.count());
        // 过滤投影浮点抖动，重复样本不重启正在进行的插值。
        if (Double.compare(next, lane) == 0 || Math.abs(next - lane) < .005) return;
        double current = currentLane(now);
        lane = next;
        previousLane = Double.isNaN(current) ? next : current;
        changeStart = now;
    }

    private float fraction(long now) {
        return Math.min(1f, (now - changeStart) / (float) CHANGE_MS);
    }

    private double currentLane(long now) {
        float t = fraction(now);
        return previousLane + (lane - previousLane) * (t * t * (3 - 2 * t));
    }

    private boolean moving(long now) {
        return !Double.isNaN(lane) && previousLane != lane && now - changeStart < CHANGE_MS;
    }

    private int frameDelay(long now) {
        if (Double.isNaN(lane)) return 0;
        if (moving(now)) return 33;
        return from != target && now - updated < 1000 ? 66 : 0;
    }

    private Header header(long now) {
        if (Double.isNaN(lane)) return guidance;
        return moving(now) ? changing : replayHeaders[LaneProjection.number(lane)];
    }

    private float offset(long now) {
        return from + (target - from) * Math.min(1, (now - updated) / 1000f);
    }

    // 避让原始转向卡、收费提示、地图标记和底部控件。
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
        removeCallbacks(nextFrame);
        removeCallbacks(this);
        host.removeOnLayoutChangeListener(this);
        host.getOverlay().remove(this);
        if (drawn) Log.i(TAG, "hidden");
    }

    private float boundary(int i) {
        return -1 + 2f * i / lanes.count();
    }

    private void strip(Path p, float left, float right) {
        p.moveTo(300 + far * left, HORIZON);
        p.lineTo(300 + far * right, HORIZON);
        p.lineTo(300 + near * right, 284);
        p.lineTo(300 + near * left, 284);
        p.close();
    }

    private float span(float y) {
        return far + (near - far) * (y - HORIZON) / DEPTH;
    }

    private void line(Canvas c, float pos, float y1, float y2, float width, int color) {
        paint.setColor(color);
        paint.setStrokeWidth(width);
        c.drawLine(300 + pos * span(y1), y1, 300 + pos * span(y2), y2, paint);
    }

    private void drawRoad(Canvas c, float phase) {
        paint.setShader(panel);
        c.drawPaint(paint);
        paint.setShader(asphalt);
        c.drawPath(road, paint);
        paint.setShader(guide);
        c.drawPath(selected, paint);
        paint.setShader(null);
        int n = lanes.count();
        for (int i = 0; i <= n; i++) {
            float pos = boundary(i);
            boolean edge = i == 0 || i == n;
            boolean left = i > 0 && lanes.selected[i-1];
            boolean right = i < n && lanes.selected[i];
            if (left != right) {
                line(c, pos, 72, 288, 13, 0x1351ffda);
                line(c, pos, 72, 288, 7, 0x2751ffda);
                line(c, pos, 72, 288, 2, 0xae53ffd2);
            }
            if (edge) {
                line(c, pos, 72, 288, 3.5f, 0xffd5ecff);
            } else {
                for (int j = -1; j < 5; j++) {
                    float a = Math.max(0, (j + phase) / 5);
                    float b = Math.min(1.02f, (j + phase) / 5 + .10f);
                    if (a >= b) continue;
                    line(c, pos, 72 + DEPTH*a*a, 72 + DEPTH*b*b, 1.4f + 2.8f*a*a,
                            left != right ? 0xffbdffec : 0xe2deefff);
                }
            }
        }
        // 雾层覆盖道路和标线，箭头保留完整对比度。
        paint.setColor(0xffffffff);
        paint.setShader(mist);
        c.drawRect(0, 64, 600, 136, paint);
        paint.setShader(horizon);
        c.save();
        c.scale(1, .32f, 300, 76);
        c.drawRect(0, -190, 600, 340, paint);
        c.restore();
        paint.setShader(null);
    }

    // 构造时把字形和标线合成同一路径，逐帧复用箭头的透视、阴影和渐变。
    private static Path specialMark(int action) {
        Path p = new Path();
        Paint font = new Paint(Paint.ANTI_ALIAS_FLAG);
        font.setTextAlign(Paint.Align.CENTER);
        if (action == LaneModel.SPECIAL_BUS) {
            font.setTextSize(37);
            font.getTextPath("公交", 0, 2, 0, -9, p);
            // 侧窗、前挡风及轮拱以反向轮廓镂空。
            Path body = new Path();
            body.moveTo(-36, 25);
            body.lineTo(-29, 7);
            body.quadTo(-27, 2, -21, 2);
            body.lineTo(30, 2);
            body.quadTo(36, 2, 36, 8);
            body.lineTo(36, 34);
            body.lineTo(-36, 34);
            body.close();
            body.moveTo(-31, 22);
            body.lineTo(-16, 22);
            body.lineTo(-16, 7);
            body.lineTo(-25, 7);
            body.close();
            for (int x = -12; x < 31; x += 15)
                body.addRoundRect(x, 7, x+11, 19, 2, 2, Path.Direction.CCW);
            for (int x = -24; x <= 24; x += 48) {
                Path arch = new Path();
                arch.addCircle(x, 35, 8, Path.Direction.CW);
                body.op(arch, Path.Op.DIFFERENCE);
                p.addCircle(x, 35, 6, Path.Direction.CW);
            }
            p.addPath(body);
            return p;
        }
        String label = action == LaneModel.SPECIAL_EMPTY ? "未划线" :
                action == LaneModel.SPECIAL_VARIABLE ? "可变" :
                action == LaneModel.SPECIAL_DEDICATED ? "专用" : "潮汐";
        int step = label.length() == 3 ? 32 : 39;
        font.setTextSize(step - 2);
        Path glyph = new Path();
        for (int i = 0; i < label.length(); i++) {
            float baseline = (i - (label.length()-1) / 2f) * step + step * .34f;
            font.getTextPath(label, i, i+1, 0, baseline, glyph);
            p.addPath(glyph);
        }
        for (int side = -1; side <= 1; side += 2) {
            int x = side * 36;
            if (action == LaneModel.SPECIAL_EMPTY || action == LaneModel.SPECIAL_TIDAL) {
                for (int y = -46; y <= 30; y += 19) {
                    p.addRect(x-3, y, x+3, y+15, Path.Direction.CW);
                    if (action == LaneModel.SPECIAL_TIDAL)
                        p.addRect(side*25-3, y, side*25+3, y+15, Path.Direction.CW);
                }
            } else {
                p.addRect(x-3, -46, x+3, 46, Path.Direction.CW);
                if (action == LaneModel.SPECIAL_VARIABLE) {
                    for (int y = -43; y < 30; y += 23) {
                        p.moveTo(side*33, y+11);
                        p.lineTo(side*24, y);
                        p.lineTo(side*20, y+4);
                        p.lineTo(side*33, y+20);
                        p.close();
                    }
                }
            }
        }
        return p;
    }

    // 普通引导放在箭尾下方的宽处，回放时移到箭头上方给车模留空。
    private void drawBusBadge(Canvas c, float center, boolean replaying) {
        float y = replaying ? 86 : 258;
        float x = 300 + center * span(y);
        float size = Math.min(replaying ? 15 : 21, (span(y) / lanes.count() - 4) / 1.25f);
        float w = size * 1.18f, h = size * .62f;
        paint.setColor(0xcd10354b);
        c.drawRoundRect(x - w, y - h, x + w, y + h, 5, 5, paint);
        text.setTextSize(size);
        text.setColor(0xffbce4fa);
        c.drawText("公交", x - text.measureText("公交") / 2, y - (text.ascent() + text.descent()) / 2, text);
    }

    private void drawArrows(Canvas c, boolean replaying) {
        int n = lanes.count();
        float y = replaying ? 141 : 187;
        float height = replaying ? .68f : 1.08f;
        // 窄车道同时收短箭身，避免只压缩横向导致回钩变成长缝。
        float width = Math.min(1.16f, 2 * span(y - 42 * height) / n / 96);
        height = Math.min(height, 1.25f * width);
        for (int i = 0; i < n; i++) {
            float center = -1 + (2f * i + 1) / n;
            if (lanes.types[i] == 1 && lanes.special[i] != LaneModel.SPECIAL_BUS) {
                drawBusBadge(c, center, replaying);
            }
            if (mainArrows[i] == null) continue;
            c.save();
            c.translate(300 + center * span(y), y);
            c.skew(center * (near - far) / DEPTH, 0);
            c.scale(width, height);
            int options = lanes.available[i];
            // 单侧回钩较宽，按整组方向居中，亮暗两层共用同一主干。
            int side = (options & LaneModel.U_LEFT) != 0 ? -1 :
                    (options & LaneModel.U_RIGHT) != 0 ? 1 : 0;
            if (lanes.special[i] != LaneModel.LEFT_IN && side != 0 && (options & (side < 0 ? LaneModel.RIGHT : LaneModel.LEFT)) == 0) {
                c.translate(-side * ((options & LaneModel.STRAIGHT) != 0 ? 13 : 20), 0);
            } else if (options == LaneModel.RIGHT) c.translate(-10, 0);
            else if (options == LaneModel.LEFT) c.translate(10, 0);
            c.translate(0, 3);
            paint.setColor(0x55132f42);
            c.drawPath(mainArrows[i], paint);
            c.translate(0, -3);
            if (otherArrows[i] != null) {
                paint.setColor(0xff78b8ae);
                c.drawPath(otherArrows[i], paint);
            }
            if (lanes.selected[i]) {
                paint.setColor(0xffffffff);
                paint.setShader(arrowLight);
                c.drawPath(mainArrows[i], paint);
                paint.setShader(null);
            } else {
                paint.setColor(0xffb0c7da);
                c.drawPath(mainArrows[i], paint);
            }
            c.restore();
        }
    }

    // 同一箭头的各分支取并集，避免交叉部位因轮廓方向相反而出现空洞。
    private static Path arrow(int mask, int available) {
        if (mask == 0) return null;
        Path p = new Path();
        p.moveTo(-7, 46);
        boolean forward = (available & LaneModel.STRAIGHT) != 0;
        p.lineTo(-6, 2);
        p.lineTo(6, 2);
        p.lineTo(7, 46);
        p.close();
        if ((mask & LaneModel.STRAIGHT) != 0) {
            Path straight = new Path();
            // 三向标线缩短直行箭翼，避免翼缘与上方横转分支粘连。
            boolean triple = (available & (LaneModel.LEFT | LaneModel.U_LEFT))
                    == (LaneModel.LEFT | LaneModel.U_LEFT);
            float wing = triple ? 17 : 21;
            float shoulder = triple ? -30 : -21;
            straight.moveTo(0, -50);
            straight.lineTo(wing, shoulder);
            straight.lineTo(6, shoulder - 3);
            straight.lineTo(6, 3);
            straight.lineTo(-6, 3);
            straight.lineTo(-6, shoulder - 3);
            straight.lineTo(-wing, shoulder);
            straight.close();
            p.op(straight, Path.Op.UNION);
        }
        for (int s = -1; s <= 1; s += 2) {
            int bend = s < 0 ? LaneModel.LEFT : LaneModel.RIGHT;
            int u = s < 0 ? LaneModel.U_LEFT : LaneModel.U_RIGHT;
            boolean stacked = (available & (bend | u)) == (bend | u);
            if ((mask & bend) != 0 && stacked) {
                // 同侧转向在上、掉头在下。三向时给直行箭头的翼尖留空。
                float top = forward ? -16 : -32;
                float head = forward ? 11 : 13;
                Path elbow = new Path();
                elbow.moveTo(-6*s, 5);
                elbow.lineTo(-6*s, top+16);
                elbow.quadTo(-6*s, top-6, 16*s, top-6);
                elbow.lineTo(27*s, top-6);
                elbow.lineTo(27*s, top-head);
                elbow.lineTo(44*s, top);
                elbow.lineTo(27*s, top+head);
                elbow.lineTo(27*s, top+6);
                elbow.lineTo(16*s, top+6);
                elbow.quadTo(6*s, top+6, 6*s, top+16);
                elbow.lineTo(6*s, 8);
                elbow.close();
                p.op(elbow, Path.Op.UNION);
            } else if ((mask & bend) != 0) {
                Path branch = new Path();
                float h = forward ? 18 : 0;
                branch.moveTo(-6*s, 6+h);
                branch.quadTo(-6*s, -5+h, 4*s, -12+h);
                branch.lineTo(20*s, -26+h);
                branch.lineTo(12*s, -34+h);
                branch.lineTo(38*s, -37+h);
                branch.lineTo(36*s, -10+h);
                branch.lineTo(28*s, -18+h);
                branch.lineTo(10*s, -2+h);
                branch.quadTo(6*s, 2+h, 6*s, 9+h);
                branch.close();
                p.op(branch, Path.Op.UNION);
            }
            if ((mask & u) != 0) {
                // 弧顶距圆心 21，箭尖低于圆心 24。直行时回钩从箭翼下方分出。
                float cy = stacked ? (forward ? 22 : 11) : (forward ? 7 : -21);
                float base = Math.max(5, cy + 4);
                Path turn = new Path();
                turn.moveTo(-6*s, base);
                turn.lineTo(-6*s, cy);
                turn.cubicTo(-6*s, cy-28, 38*s, cy-28, 38*s, cy);
                turn.lineTo(38*s, cy+6);
                turn.lineTo(47*s, cy+5);
                turn.lineTo(32*s, cy+24);
                turn.lineTo(17*s, cy+5);
                turn.lineTo(26*s, cy+6);
                turn.lineTo(26*s, cy);
                turn.cubicTo(26*s, cy-13, 6*s, cy-13, 6*s, cy);
                turn.lineTo(6*s, base);
                turn.close();
                p.op(turn, Path.Op.UNION);
            }
        }
        return p;
    }

    @Override protected void onDraw(Canvas c) {
        long now = SystemClock.uptimeMillis();
        if (!drawn) {
            Log.i(TAG, shownLog);
            drawn = true;
        }
        int number = LaneProjection.number(lane);
        if (number != lastNumber && number > 0) Log.i(TAG, replayHeaders[number].log);
        lastNumber = number;

        c.save();
        c.scale(getWidth() / 600f, getHeight() / 284f);
        c.clipPath(clip);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xffffffff);
        drawRoad(c, offset(now) % 24 / 24);
        drawArrows(c, !Double.isNaN(lane));
        if (!Double.isNaN(lane)) {
            float pos = -1 + (2 * (float) currentLane(now) - 1) / lanes.count();
            float t = fraction(now);
            float delta = (float) (lane - previousLane);
            float envelope = 4 * t * (1 - t);
            float yaw = Math.abs(delta) < .03f ? 0 : Math.max(-6, Math.min(6, delta * 12)) * envelope;
            vehicle.draw(c, 300 + pos * span(228), yaw, envelope);
        }
        header(now).draw(c);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1);
        paint.setColor(0xffffffff);
        paint.setShader(rim);
        c.drawRoundRect(.5f, .5f, 599.5f, 283.5f, 17.5f, 17.5f, paint);
        paint.setShader(null);
        c.restore();
        int delay = frameDelay(now);
        if (delay != 0) {
            // 外部重绘或更快的导航回调到达时，最多保留一次待执行刷新。
            removeCallbacks(nextFrame);
            postDelayed(nextFrame, delay);
        }
    }

    /** 车模局部坐标以车头中心为原点。两侧轮廓镜像复用，车尾宽于车头。 */
    private static final class Vehicle {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
        private final Path body = new Path(), front = new Path(), roof = new Path();
        private final Path rear = new Path(), reflection = new Path(), deck = new Path();
        private final Path shoulder = new Path(), window = new Path(), mirror = new Path();
        private final Path bumper = new Path(), diffuser = new Path(), lamp = new Path();
        private final Path wing = new Path(), indicator = new Path(), tyre = new Path();
        private final Shader silver = new LinearGradient(-50, 0, 50, 0, new int[]{
                0xff5f7b99, 0xffeffaff, 0xffacc4d8, 0xfff8fdff, 0xffe8f2fa,
                0xff9fbad2, 0xffffffff, 0xff56708f},
                new float[]{0, .07f, .17f, .36f, .67f, .84f, .93f, 1}, Shader.TileMode.CLAMP);
        private final Shader canopy = vertical(25, 58, 0xff94b2cc, 0xfff9fdff, 0xffd2e5f5, 0xffadc6dc);
        private final Shader windshield = vertical(10, 32, 0xff6e94b5, 0xff2a4768, 0xff101f36);
        private final Shader glass = vertical(51, 86, 0xff091626, 0xff294967, 0xff0b192e);
        private final Shader flank = vertical(33, 97, 0xffb4cada, 0xffffffff, 0xff8caac4, 0xfff3fcff);
        private final Shader trunk = vertical(83, 99, 0xff91b0cb, 0xfff4fcff, 0xff839eb9);
        private final Shader tail = vertical(98, 121, 0xff637b94, 0xffeaf5ff, 0xff9bb1c8, 0xff415b79);
        private final Shader trim = vertical(111, 126, 0xff314761, 0xff081321);
        private final Shader glow = light(0xffe3f9ff);

        Vehicle() {
            body.moveTo(0, 0);
            body.cubicTo(31, 0, 36, 4, 38, 15);
            body.lineTo(47, 68);
            body.cubicTo(51, 80, 51, 103, 47, 114);
            body.quadTo(44, 124, 0, 123);
            body.quadTo(-44, 124, -47, 114);
            body.cubicTo(-51, 103, -51, 80, -47, 68);
            body.lineTo(-38, 15);
            body.cubicTo(-36, 4, -31, 0, 0, 0);
            body.close();

            front.moveTo(-34, 16);
            front.cubicTo(-32, 6, 32, 6, 34, 16);
            front.lineTo(29, 36);
            front.lineTo(-29, 36);
            front.close();
            roof.moveTo(-29, 31);
            roof.cubicTo(-27, 25, 27, 25, 29, 31);
            roof.lineTo(33, 58);
            roof.quadTo(0, 61, -33, 58);
            roof.close();

            rear.moveTo(-29, 54);
            rear.cubicTo(-26, 50, 26, 50, 29, 54);
            rear.lineTo(39, 81);
            rear.cubicTo(39, 88, -39, 88, -39, 81);
            rear.close();
            reflection.moveTo(-28, 54);
            reflection.quadTo(-21, 52, -4, 52);
            reflection.lineTo(21, 85);
            reflection.lineTo(2, 86);
            reflection.close();
            reflection.moveTo(1, 52);
            reflection.lineTo(5, 52);
            reflection.lineTo(29, 84);
            reflection.lineTo(26, 85);
            reflection.close();

            window.moveTo(36, 22);
            window.quadTo(41, 43, 44, 75);
            window.lineTo(34, 54);
            window.lineTo(31, 33);
            window.close();
            shoulder.moveTo(35, 33);
            shoulder.quadTo(42, 70, 49, 78);
            shoulder.lineTo(48, 94);
            shoulder.lineTo(39, 82);
            shoulder.lineTo(32, 52);
            shoulder.close();
            mirror.moveTo(38, 36);
            mirror.cubicTo(42, 31, 53, 32, 53, 39);
            mirror.quadTo(52, 43, 42, 41);
            mirror.lineTo(38, 45);
            mirror.close();
            tyre.addRoundRect(34, 98, 47, 126, 4, 4, Path.Direction.CW);

            deck.moveTo(-44, 83);
            deck.quadTo(0, 90, 44, 83);
            deck.lineTo(48, 94);
            deck.quadTo(0, 101, -48, 94);
            deck.close();
            bumper.moveTo(-49, 97);
            bumper.quadTo(0, 104, 49, 97);
            bumper.lineTo(46, 115);
            bumper.quadTo(0, 128, -46, 115);
            bumper.close();
            diffuser.moveTo(-47, 110);
            diffuser.lineTo(-36, 114);
            diffuser.lineTo(-27, 112);
            diffuser.quadTo(0, 115, 27, 112);
            diffuser.lineTo(36, 114);
            diffuser.lineTo(47, 110);
            diffuser.lineTo(45, 119);
            diffuser.cubicTo(40, 126, -40, 126, -45, 119);
            diffuser.close();

            lamp.moveTo(-48, 94);
            lamp.quadTo(0, 101, 48, 94);
            wing.moveTo(48, 92);
            wing.lineTo(46, 101);
            wing.lineTo(29, 101);
            wing.lineTo(17, 97);
            wing.close();
            indicator.moveTo(47, 93);
            indicator.lineTo(45, 100);
            indicator.lineTo(28, 99);
            indicator.lineTo(22, 97);
            indicator.close();
        }

        private void fill(Canvas c, Path path, Shader shader) {
            p.setColor(0xffffffff);
            p.setShader(shader);
            c.drawPath(path, p);
            p.setShader(null);
        }

        private void solid(Canvas c, Path path, int color) {
            p.setColor(color);
            c.drawPath(path, p);
        }

        private void stroke(Canvas c, Path path, float width, int color) {
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(width);
            solid(c, path, color);
            p.setStyle(Paint.Style.FILL);
        }

        // 径向渐变本身提供颜色，单独用透明度控制亮度。
        private void halo(Canvas c, float x, float y, float w, float h, Shader shader, int alpha) {
            c.save();
            c.translate(x, y);
            c.scale(w, h);
            p.setShader(shader);
            p.setAlpha(alpha);
            c.drawCircle(0, 0, 1, p);
            p.setShader(null);
            c.restore();
        }

        private static Shader light(int color) {
            return new RadialGradient(0, 0, 1, new int[]{color, color & 0x88ffffff, color & 0xffffff},
                    new float[]{0, .48f, 1}, Shader.TileMode.CLAMP);
        }
        private final Shader shade = light(0xff010914), red = light(0xffff183b), amber = light(0xffffa100);

        void draw(Canvas c, float x, float yaw, float pulse) {
            c.save();
            c.translate(x, 228);
            c.rotate(yaw);
            c.scale(.67f, .69f);
            c.translate(0, -63);
            halo(c, 0, 77, 68, 73, shade, 172);
            halo(c, 0, 114, 61, 24, shade, 224);
            for (int s = -1; s <= 1; s += 2) {
                c.save();
                c.scale(s, 1);
                halo(c, 23, 4, 23, 34, glow, 91);
                solid(c, tyre, 0xff08111d);
                stroke(c, mirror, 2, 0xff162e41);
                fill(c, mirror, flank);
                c.restore();
            }
            stroke(c, body, 2, 0xff314c65);
            fill(c, body, silver);
            fill(c, front, windshield);
            fill(c, roof, canopy);
            fill(c, rear, glass);
            solid(c, reflection, 0x405f9fdd);
            for (int s = -1; s <= 1; s += 2) {
                c.save();
                c.scale(s, 1);
                solid(c, window, 0xff132b43);
                fill(c, shoulder, flank);
                p.setStrokeWidth(1.6f);
                p.setColor(0xfff7ffff);
                c.drawLine(30, 51, 42, 82, p);
                c.drawLine(24, 5, 34, 10, p);
                c.restore();
            }
            fill(c, deck, trunk);
            fill(c, bumper, tail);
            fill(c, diffuser, trim);
            p.setColor(0xff31455d);
            c.drawRoundRect(-12, 104, 12, 110, 1, 1, p);
            p.setColor(0xff93a8bc);
            c.drawLine(-23, 117, 23, 117, p);
            stroke(c, lamp, 7, 0xff510a20);
            stroke(c, lamp, 11, 0x44ff1436);
            stroke(c, lamp, 4, 0xffff1231);
            stroke(c, lamp, 1.5f, 0xffffb7aa);
            for (int s = -1; s <= 1; s += 2) {
                c.save();
                c.scale(s, 1);
                halo(c, 37, 98, 26, 15, red, 147);
                solid(c, wing, 0xffff1536);
                p.setColor(0xffffafaf);
                c.drawLine(23, 97, 45, 95, p);
                if (s * yaw > 0) {
                    halo(c, 38, 97, 26, 19, amber, (int) (220 * pulse));
                    solid(c, indicator, ((int) (255 * pulse) << 24) | 0xffca34);
                }
                c.restore();
            }
            c.restore();
        }
    }
}
