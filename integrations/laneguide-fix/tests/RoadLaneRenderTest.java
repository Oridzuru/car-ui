package com.autonavi.portable;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.location.Location;
import android.location.LocationManager;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;

import java.io.File;
import java.io.FileOutputStream;
import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.time.Duration;
import java.util.List;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.annotation.LooperMode;
import org.robolectric.shadows.ShadowBuild;
import org.robolectric.shadows.ShadowSystemClock;

import static java.util.Arrays.asList;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

/** 从真实注入入口到原生 Canvas，回放数据只写入 Robolectric 的临时应用目录。 */
@RunWith(RobolectricTestRunner.class)
@Config(manifest=Config.NONE, sdk=29, qualifiers="w960dp-h540dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
public class RoadLaneRenderTest {
    private static final List<Integer> BACK = asList(1, 2, 0, 4, 3);
    private static final List<Integer> FRONT = asList(255, 0, 0, 0, 255);
    private ActivityController<Activity> controller;
    private Activity activity;
    private ViewGroup host;

    @Before public void setup() throws Exception {
        controller = Robolectric.buildActivity(Activity.class).setup();
        activity = controller.get();
        host = activity.findViewById(android.R.id.content);
        host.layout(0, 0, 1920, 1080);
        ShadowBuild.setHardware("ranchu");
        File fixture = new File(activity.getExternalFilesDir(null), "carui-lane-replay-v1.json");
        Files.writeString(fixture.toPath(), "{\"expires\":" + (System.currentTimeMillis()/1000 + 600)
                + ",\"coordinates\":[[114,22],[114,22.01]]}");
        fix(3);
    }

    @After public void cleanup() {
        RoadLaneView.hide(this);
        controller.pause().stop().destroy();
    }

    private void fix(double lane) {
        Location fix = new Location(LocationManager.GPS_PROVIDER);
        fix.setLatitude(22.002);
        fix.setLongitude(114 + (lane - 3) * 3.6 / (111195 * Math.cos(Math.toRadians(22.002))));
        fix.setElapsedRealtimeNanos(SystemClock.elapsedRealtimeNanos());
        fix.setTime(System.currentTimeMillis());
        fix.setAccuracy(1);
        shadowOf(activity.getSystemService(LocationManager.class)).simulateLocation(fix);
    }

    private static Object read(Object view, String name) throws Exception {
        Field field = (view == null ? RoadLaneView.class : view.getClass()).getDeclaredField(name);
        field.setAccessible(true);
        return field.get(view);
    }

    private RoadLaneView show(List<Integer> front) throws Exception {
        return show(BACK, front);
    }

    private RoadLaneView show(List<Integer> back, List<Integer> front) throws Exception {
        RoadLaneView.show(this, host, back, front, false);
        assertTrue(RoadLaneView.hasGuidance(this));
        return (RoadLaneView) ((WeakReference<?>) read(null, "active")).get();
    }

    private static void save(Bitmap image, String file) throws Exception {
        try (FileOutputStream out = new FileOutputStream(new File(System.getProperty("lane.output"), file))) {
            assertTrue(image.compress(Bitmap.CompressFormat.PNG, 100, out));
        }
    }

    private static Object at(RoadLaneView view, String method, long now) throws Exception {
        Method fn = RoadLaneView.class.getDeclaredMethod(method, long.class);
        fn.setAccessible(true);
        return fn.invoke(view, now);
    }

    @Test public void reuseAndExpiry() throws Exception {
        ShadowBuild.setHardware("qcom");
        RoadLaneView view = show(FRONT);
        Object paths = read(view, "mainArrows");
        long before = (long) read(view, "updated");
        ShadowSystemClock.advanceBy(Duration.ofSeconds(7));
        RoadLaneView.show(this, host, BACK, FRONT, true);
        assertEquals(View.INVISIBLE, view.getVisibility());
        assertTrue((long) read(view, "updated") > before);
        assertSame(view, show(FRONT));
        assertSame(paths, read(view, "mainArrows"));
        assertEquals(View.VISIBLE, view.getVisibility());
        shadowOf(activity.getMainLooper()).idleFor(Duration.ofSeconds(2));
        assertTrue(RoadLaneView.hasGuidance(this));
        shadowOf(activity.getMainLooper()).idleFor(Duration.ofSeconds(6));
        assertFalse(RoadLaneView.hasGuidance(this));
        RoadLaneView next = show(FRONT);
        RoadLaneView changed = show(BACK);
        assertNotSame(next, changed);
        Object other = new Object();
        RoadLaneView.show(other, host, BACK, BACK, false);
        assertFalse(RoadLaneView.hasGuidance(this));
        assertTrue(RoadLaneView.hasGuidance(other));
        RoadLaneView.hide(other);
        RoadLaneView firstHost = show(FRONT);
        ViewGroup decor = (ViewGroup) activity.getWindow().getDecorView();
        decor.layout(0, 0, 1920, 1080);
        RoadLaneView.show(this, decor, BACK, FRONT, false);
        RoadLaneView secondHost = (RoadLaneView) ((WeakReference<?>) read(null, "active")).get();
        assertNotSame(firstHost, secondHost);
        assertSame(decor, read(secondHost, "host"));
    }

    @Test public void guangzhouBusAndStaticGuidance() throws Exception {
        ShadowBuild.setHardware("qcom");
        List<Integer> back = asList(0,11,1,0,0,3,3);
        List<Integer> front = asList(0,255,255,0,0,255,255);
        RoadLaneView original = show(back, front);
        RoadLaneView.show(this, host, back, front, asList(1,0,0,0,0,0,0), false);
        RoadLaneView view = (RoadLaneView) ((WeakReference<?>) read(null, "active")).get();
        assertNotSame(original, view);
        LaneModel model = (LaneModel) read(view, "lanes");
        assertEquals(3, model.recommended);
        assertTrue(model.selected[0]);
        assertEquals(LaneModel.STRAIGHT, model.directions[0]);
        assertTrue(Double.isNaN((double) read(view, "lane")));
        Bitmap card = Bitmap.createBitmap(600, 284, Bitmap.Config.ARGB_8888);
        RoadLaneView.progress(this, 130, 42, false);
        view.draw(new Canvas(card));
        checkMark(card, 0, 7, 0, true);
        int glyph = 0;
        for (int y = 245; y < 272; y++) {
            for (int x = 54; x < 100; x++) {
                if (card.getPixel(x, y) == 0xffbce4fa) glyph++;
            }
        }
        assertTrue("公交角标缺失", glyph > 20);
        RoadLaneView.progress(this, 118, 42, false);
        long now = SystemClock.uptimeMillis();
        assertEquals(0, at(view, "frameDelay", now));
        ShadowSystemClock.advanceBy(Duration.ofMillis(330));
        Bitmap after = Bitmap.createBitmap(600, 284, Bitmap.Config.ARGB_8888);
        view.draw(new Canvas(after));
        assertTrue(card.sameAs(after));
        save(card, "p1-lane-opt.png");
        card.recycle();
        after.recycle();
    }

    @Test public void specialBusHasNoDuplicateBadge() throws Exception {
        ShadowBuild.setHardware("qcom");
        List<Integer> back = asList(21,0,0,0,0,0);
        List<Integer> front = asList(255,0,0,0,0,0);
        Bitmap plain = Bitmap.createBitmap(600, 284, Bitmap.Config.ARGB_8888);
        show(back, front).draw(new Canvas(plain));
        RoadLaneView.show(this, host, back, front, asList(1,0,0,0,0,0), false);
        RoadLaneView view = (RoadLaneView) ((WeakReference<?>) read(null, "active")).get();
        Bitmap tagged = Bitmap.createBitmap(600, 284, Bitmap.Config.ARGB_8888);
        view.draw(new Canvas(tagged));
        assertTrue(plain.sameAs(tagged));
        plain.recycle();
        tagged.recycle();
    }

    @Test public void interpolationAndFrameBudget() throws Exception {
        RoadLaneView view = show(FRONT);
        RoadLaneView.progress(this, 500, 42, false);
        long start = SystemClock.uptimeMillis();
        assertEquals(0, at(view, "frameDelay", start));
        fix(2);
        RoadLaneView.progress(this, 490, 42, false);
        assertEquals(33, at(view, "frameDelay", start));
        assertEquals(2.5, (double) at(view, "currentLane", start + 325), .001);
        assertEquals(33, at(view, "frameDelay", start + 649));
        assertEquals(66, at(view, "frameDelay", start + 650));
        assertEquals(66, at(view, "frameDelay", start + 999));
        assertEquals(0, at(view, "frameDelay", start + 1000));
        ShadowSystemClock.advanceBy(Duration.ofMillis(325));
        // 相同位置的新回调不能重新启动变道计时。
        RoadLaneView.progress(this, 490, 42, false);
        assertEquals(2, (double) at(view, "currentLane", start + 650), .001);
        assertEquals(0, at(view, "frameDelay", start + 650));
        assertEquals("模拟定位 · 左起第 2 道", read(at(view, "header", start + 650), "title"));
        ShadowSystemClock.advanceBy(Duration.ofMillis(325));
        Bitmap settled = Bitmap.createBitmap(600, 284, Bitmap.Config.ARGB_8888);
        view.draw(new Canvas(settled));
        checkLights(settled, 1, 206, 0);
        settled.recycle();
    }

    @Test public void nonContiguousLabelAndReplayLoss() throws Exception {
        RoadLaneView view = show(asList(255, 0, 255, 0, 255));
        Object header = at(view, "header", SystemClock.uptimeMillis());
        assertEquals("推荐 2 条", read(header, "label"));
        assertTrue((float) read(header, "titleEnd") < (float) read(header, "labelStart"));
        RoadLaneView.pause(this);
        assertEquals(View.INVISIBLE, view.getVisibility());
        ShadowSystemClock.advanceBy(Duration.ofSeconds(3));
        RoadLaneView.progress(this, 500, 42, false);
        assertEquals(View.VISIBLE, view.getVisibility());
        assertTrue(Double.isNaN((double) read(view, "lane")));
        assertEquals("推荐车道", read(at(view, "header", SystemClock.uptimeMillis()), "title"));
        RoadLaneView.progress(this, 499, 43, false);
        assertFalse(RoadLaneView.hasGuidance(this));
    }

    // 校验实际像素中的尾灯位置、转向灯方向及非回放画面的缺车状态。
    private static void checkLights(Bitmap image, int scale, int center, int direction) {
        int red = 0, amberLeft = 0, amberRight = 0;
        for (int y = 240; y < 269; y++) {
            for (int x = 0; x < 600; x++) {
                int pixel = image.getPixel(x * scale, y * scale);
                if (Color.red(pixel) < 230 || Color.blue(pixel) > 115) continue;
                if (Color.green(pixel) < 95) {
                    red++;
                    assertTrue(Math.abs(x - center) < 39);
                } else if (Color.green(pixel) > 150) {
                    if (x < center) amberLeft++;
                    else amberRight++;
                }
            }
        }
        if (center < 0) assertEquals(0, red + amberLeft + amberRight);
        else assertTrue(red > 30);
        assertEquals(direction < 0, amberLeft > 5);
        assertEquals(direction > 0, amberRight > 5);
    }

    @Test public void renderSpecialLanes() throws Exception {
        Bitmap sheet = Bitmap.createBitmap(1200, 1136, Bitmap.Config.ARGB_8888);
        Canvas grid = new Canvas(sheet);
        grid.drawColor(0xff050d19);
        List<Integer> special = asList(21,22,23,24,25,0);
        List<Integer> merge = asList(13,14,0);
        List<List<Integer>> backs = asList(
                asList(0,4,21), asList(0,5,0,22), special, special, merge, merge,
                asList(5,14,0,21,23,25,22), asList(21,23,0,25,22));
        List<List<Integer>> fronts = asList(
                asList(0,0,255), asList(255,255,0,255),
                asList(255,255,255,255,255,0), asList(21,22,23,24,25,255),
                asList(255,255,0), asList(0,14,255),
                asList(5,1,0,255,23,255,255), asList(21,255,0,25,255));
        for (int i = 0; i < backs.size(); i++) {
            ShadowBuild.setHardware(i == 7 ? "ranchu" : "qcom");
            RoadLaneView view = show(backs.get(i), fronts.get(i));
            assertEquals(i != 7, Double.isNaN((double) read(view, "lane")));
            grid.save();
            grid.translate(i % 2 * 600, i / 2 * 284);
            view.draw(grid);
            grid.restore();
        }
        save(sheet, "special-lanes-fix.png");
        checkMark(sheet, 0, 3, 2, false);
        checkMark(sheet, 1, 4, 3, false);
        for (int i = 0; i < 5; i++) {
            checkMark(sheet, 2, 6, i, false);
            checkMark(sheet, 3, 6, i, true);
        }
        sheet.recycle();
    }

    // 沿车道中轴取样，排除两侧边线，只统计标记本身的实色像素。
    private static void checkMark(Bitmap sheet, int card, int count, int index, boolean selected) {
        int grey = 0, white = 0;
        for (int y = 155; y < 220; y++) {
            float span = Math.min(280, count * 82) * (.43f + .57f * (y-72) / 212);
            int cx = card % 2 * 600 + Math.round(300 + ((2f*index+1)/count-1)*span);
            for (int x = cx-17; x <= cx+17; x++) {
                int pixel = sheet.getPixel(x, card / 2 * 284 + y);
                if (pixel == 0xffb0c7da) grey++;
                if (Color.red(pixel) >= 235 && Color.green(pixel) >= 250) white++;
            }
        }
        assertTrue("card=" + card + " lane=" + index + " grey=" + grey + " white=" + white,
                selected ? white > 80 && grey == 0 : grey > 80 && white == 0);
    }

    @Test public void renderUTurns() throws Exception {
        Bitmap sheet = Bitmap.createBitmap(1200, 1136, Bitmap.Config.ARGB_8888);
        Canvas grid = new Canvas(sheet);
        grid.drawColor(0xff050d19);
        List<List<Integer>> backs = asList(
                asList(5, 9, 10, 8), asList(11, 16, 12),
                asList(0, 11, 1, 0, 0, 3, 3), asList(11, 1, 0, 0, 0, 3),
                asList(11, 9, 16, 10, 12), asList(17, 18, 19, 20),
                asList(0, 1, 2, 3, 4, 6, 7), asList(11, 5, 9, 16, 10, 8, 12));
        List<List<Integer>> fronts = asList(
                backs.get(0), backs.get(1),
                asList(0, 255, 255, 0, 0, 255, 255), asList(255, 255, 0, 0, 0, 255),
                asList(1, 5, 0, 0, 8), backs.get(5), backs.get(6), backs.get(7));
        for (int i = 0; i < backs.size(); i++) {
            ShadowBuild.setHardware(i == 4 ? "ranchu" : "qcom");
            RoadLaneView view = show(backs.get(i), fronts.get(i));
            assertEquals(i != 4, Double.isNaN((double) read(view, "lane")));
            grid.save();
            grid.translate(i % 2 * 600, i / 2 * 284);
            view.draw(grid);
            grid.restore();
        }
        // 沿透视方向依次采样上方转向、净空、下方掉头，覆盖实测七道和六道。
        checkSeparated(sheet, 185, 451, 180, 462, 167, 486);
        checkSeparated(sheet, 737, 448, 728, 461, 708, 487);
        // 三向箭头还需保留直行翼下的净空。
        checkSeparated(sheet, 880, 170, 880, 185, 880, 224);
        checkSeparated(sheet, 902, 150, 902, 158, 902, 169);
        // 五道回放第一道推荐左转，掉头只保留灰绿色。
        assertTrue(Color.red(sheet.getPixel(169, 688)) > 230);
        assertEquals(0xff78b8ae, sheet.getPixel(143, 723));
        save(sheet, "arrows-uturn-fix.png");
        sheet.recycle();
    }

    private static void checkSeparated(Bitmap image, int x1, int y1, int gapX, int gapY,
                                       int x2, int y2) {
        assertTrue("上方箭头缺失", Color.red(image.getPixel(x1, y1)) > 145);
        assertTrue("分支粘连", Color.red(image.getPixel(gapX, gapY)) < 90);
        assertTrue("下方箭头缺失", Color.red(image.getPixel(x2, y2)) > 145);
    }

    @Test public void renderFourStates() throws Exception {
        Bitmap sheet = Bitmap.createBitmap(2472, 1208, Bitmap.Config.ARGB_8888);
        Canvas grid = new Canvas(sheet);
        grid.drawColor(0xff050d19);
        String[] names = {"01-straight.png", "02-change-left.png", "03-change-right.png", "04-guidance-only.png"};
        for (int i = 0; i < names.length; i++) {
            // 四张独立场景切换了定位和硬件环境。
            RoadLaneView.hide(this);
            fix(3);
            if (i == 3) ShadowBuild.setHardware("qcom");
            RoadLaneView view = show(FRONT);
            assertEquals(i == 3, read(view, "replay") == null);
            assertEquals(i == 3, Double.isNaN((double) read(view, "lane")));
            RoadLaneView.progress(this, 500, 42, false);
            if (i == 1 || i == 2) {
                fix(i == 1 ? 2 : 4);
                RoadLaneView.progress(this, 482, 42, false);
                ShadowSystemClock.advanceBy(Duration.ofMillis(325));
            }
            String title = (String) read(at(view, "header", SystemClock.uptimeMillis()), "title");
            assertEquals(i != 3, title.contains("模拟定位"));
            assertEquals(i == 1 || i == 2, title.contains("变道中"));
            Bitmap bmp = Bitmap.createBitmap(2400, 1136, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(bmp);
            canvas.scale(4, 4);
            view.draw(canvas);
            assertEquals(0, bmp.getPixel(0, 0));
            assertTrue((bmp.getPixel(1200, 480) >>> 24) > 240);
            int direction = i == 1 ? -1 : i == 2 ? 1 : 0;
            checkLights(bmp, 4, i == 3 ? -1 : 300 + 48 * direction, direction);
            save(bmp, names[i]);
            int x = 24 + (i % 2) * 1224, y = 24 + (i / 2) * 592;
            grid.drawBitmap(bmp, null, new Rect(x, y, x+1200, y+568), new Paint(Paint.FILTER_BITMAP_FLAG));
            bmp.recycle();
        }
        save(sheet, "comparison-4up.png");
        sheet.recycle();
    }
}
