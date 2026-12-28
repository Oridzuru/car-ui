"""对真实回调样本执行 Java 模型，并校验新增 DEX 可重复编译。"""
import os
import sys
import zipfile
import tempfile
import unittest
from pathlib import Path

HERE = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(HERE))
sys.path.insert(1, str(HERE.parents[1] / "scripts"))

from project import ANDROID, CACHE, JAVA_HOME, PROJECT, run


class RoadLaneTest(unittest.TestCase):
    def test_lane_model(self):
        with tempfile.TemporaryDirectory() as work:
            run([JAVA_HOME / 'bin/javac', '-encoding', 'UTF-8', '-d', work,
                 HERE / 'src/com/autonavi/portable/LaneModel.java',
                 HERE / 'src/com/autonavi/portable/LaneProjection.java', HERE / 'tests/LaneModelTest.java'])
            run([JAVA_HOME / 'bin/java', '-ea', '-cp', work, 'com.autonavi.portable.LaneModelTest'])

    def test_trip_tracker(self):
        with tempfile.TemporaryDirectory() as work:
            run([JAVA_HOME / 'bin/javac', '-encoding', 'UTF-8', '-cp', ANDROID, '-d', work,
                 HERE / 'src/com/autonavi/portable/PortableTripTracker.java',
                 HERE / 'tests/TripTrackerTest.java'])
            run([JAVA_HOME / 'bin/java', '-ea', '-cp', os.pathsep.join([work, str(ANDROID)]),
                 'com.autonavi.portable.TripTrackerTest'])

    def test_road_lane_dex(self):
        from road_lane import compile_road_lane
        with tempfile.TemporaryDirectory() as work:
            first = compile_road_lane(Path(work) / 'a')
            self.assertTrue(first.startswith(b'dex\n'))
            self.assertIn(b'Lcom/autonavi/portable/RoadLaneView;', first)
            self.assertIn(b'Lcom/autonavi/portable/PortableTripTracker;', first)
            self.assertEqual(first, compile_road_lane(Path(work) / 'b'))

    def test_native_render(self):
        """在独立临时目录运行 Android 10 原生绘图，避免改写共享测试缓存。"""
        lib = CACHE / 'lib'
        output = PROJECT / 'outputs/laneguide-fix/visual-check'
        output.mkdir(parents=True, exist_ok=True)
        with tempfile.TemporaryDirectory() as work:
            classes = Path(work)
            jars = sorted(lib.glob('*.jar'))
            for aar in sorted(lib.glob('*.aar')):
                if not aar.with_suffix('.jar').exists():
                    jar = classes / aar.with_suffix('.jar').name
                    with zipfile.ZipFile(aar) as archive:
                        jar.write_bytes(archive.read('classes.jar'))
                    jars.append(jar)
            cp = os.pathsep.join(map(str, [classes, ANDROID, *jars]))
            run([JAVA_HOME / 'bin/javac', '-encoding', 'UTF-8', '-cp', cp, '-d', classes,
                 *sorted((HERE / 'src/com/autonavi/portable').glob('*.java')),
                 PROJECT / 'tests/android/HeadUnitSdkProvider.java',
                 HERE / 'tests/RoadLaneRenderTest.java'])
            service = classes / 'META-INF/services/org.robolectric.pluginapi.SdkProvider'
            service.parent.mkdir(parents=True)
            service.write_text('com.xy.launcher.mode2.HeadUnitSdkProvider\n')
            run([JAVA_HOME / 'bin/java', '-Drobolectric.offline=true',
                 '-Drobolectric.dependency.dir=' + str(CACHE / 'android'),
                 '-Dlane.output=' + str(output), '-cp', cp, 'org.junit.runner.JUnitCore',
                 'com.autonavi.portable.RoadLaneRenderTest'])
