"""对真实回调样本执行 Java 模型，并校验新增 DEX 可重复编译。"""
import sys
import tempfile
import unittest
from pathlib import Path

HERE = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(HERE))
sys.path.insert(1, str(HERE.parents[1] / "scripts"))

from project import JAVA_HOME, run


class RoadLaneTest(unittest.TestCase):
    def test_lane_model(self):
        with tempfile.TemporaryDirectory() as work:
            run([JAVA_HOME / 'bin/javac', '-encoding', 'UTF-8', '-d', work,
                 HERE / 'src/com/autonavi/portable/LaneModel.java',
                 HERE / 'src/com/autonavi/portable/LaneProjection.java', HERE / 'tests/LaneModelTest.java'])
            run([JAVA_HOME / 'bin/java', '-ea', '-cp', work, 'com.autonavi.portable.LaneModelTest'])

    def test_road_lane_dex(self):
        from road_lane import compile_road_lane
        with tempfile.TemporaryDirectory() as work:
            first = compile_road_lane(Path(work) / 'a')
            self.assertTrue(first.startswith(b'dex\n'))
            self.assertIn(b'Lcom/autonavi/portable/RoadLaneView;', first)
            self.assertEqual(first, compile_road_lane(Path(work) / 'b'))
