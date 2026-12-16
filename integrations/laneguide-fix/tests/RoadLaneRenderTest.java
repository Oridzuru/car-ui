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
    private Activity activity;
    private ViewGroup host;

    @Before public void setup() throws Exception {
        activity = Robolectric.buildActivity(Activity.class).setup().get();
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
        activity.finish();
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
        RoadLaneView.show(this, host, BACK, front, false);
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

    @Test public void renderFourStates() throws Exception {
        Bitmap sheet = Bitmap.createBitmap(2472, 1208, Bitmap.Config.ARGB_8888);
        Canvas grid = new Canvas(sheet);
        grid.drawColor(0xff050d19);
        String[] names = {"01-straight.png", "02-change-left.png", "03-change-right.png", "04-guidance-only.png"};
        for (int i = 0; i < names.length; i++) {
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
