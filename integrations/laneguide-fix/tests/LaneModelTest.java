package com.autonavi.portable;

import static java.util.Arrays.asList;
import java.util.List;

public class LaneModelTest {
    public static void main(String[] args) {
        // WGS84 样本，参考线为左起第 3 道中心。
        LaneProjection northbound = new LaneProjection(new double[]{114, 114}, new double[]{22, 22.01});
        double east = 3.6 / (111195.0 * Math.cos(Math.toRadians(22)));
        assert Math.abs(northbound.match(114, 22.002, 5) - 3) < .01;
        assert Math.abs(northbound.match(114 + east, 22.002, 5) - 4) < .01;
        assert Math.abs(northbound.match(114 - east, 22.002, 5) - 2) < .01;
        assert Double.isNaN(northbound.match(114 + 3 * east, 22.002, 5));
        assert Double.isNaN(northbound.match(114, 22.1, 5));
        assert Double.isNaN(northbound.match(114, 22.002, 3));
        LaneProjection west = new LaneProjection(new double[]{114, 114, 113.99}, new double[]{22,22,22});
        assert Math.abs(west.match(113.999, 22 + 3.6 / 111195.0, 4) - 4) < .01;
        assert LaneProjection.number(3.48) == 0;
        assert LaneProjection.number(3.1) == 3;
        // 深圳 G4 和北环的普通车道回调样本。
        List<Integer> five = asList(0, 0, 0, 0, 0);
        LaneModel g4 = LaneModel.read(five, asList(0, 0, 0, 255, 255));
        assert g4.count() == 5 && g4.recommended == 3;
        assert g4.selected[2] && !g4.selected[3];
        assert g4.label.equals("左侧 3 条");
        List<Integer> front = asList(0, 0, 0, 255, 255);
        LaneModel bus = LaneModel.read(five, front, asList(1,0,0,0,0));
        assert bus.selected[0] && bus.directions[0] == LaneModel.STRAIGHT && bus.types[0] == 1;
        assert bus.recommended == g4.recommended && bus.label.equals(g4.label);
        assert !bus.sameTopology(g4);
        assert bus.sameTopology(LaneModel.read(five, front, asList((byte)1,0,0,0,0)));
        assert g4.sameTopology(LaneModel.read(five, front, asList(1,0)));
        assert g4.sameTopology(LaneModel.read(five, front, asList(null,0,0,0,0)));
        assert !g4.sameTopology(LaneModel.read(asList(2,0,0,0,0), front));
        assert !g4.sameTopology(LaneModel.read(asList(13,0,0,0,0), front));
        assert !g4.sameTopology(LaneModel.read(five, five));
        assert !LaneModel.read(asList(2,0), asList(0,255)).sameTopology(
                LaneModel.read(asList(2,0), asList(1,255)));
        LaneModel north = LaneModel.read(asList(0,0,0,0,3), asList(0,0,0,0,255));
        assert north.recommended == 4 && north.directions[4] == LaneModel.RIGHT;
        LaneModel empty = LaneModel.read(asList(0,0,0,22), asList(0,0,0,255));
        assert empty.count() == 4 && empty.directions[3] == 0 && !empty.selected[3];
        LaneModel dongguan = LaneModel.read(asList(0,4,21), asList(0,0,255));
        assert dongguan.recommended == 2 && dongguan.special[2] == LaneModel.SPECIAL_BUS;
        LaneModel guangzhou = LaneModel.read(asList(0,5,0,22), asList(255,255,0,255));
        assert guangzhou.special[3] == LaneModel.SPECIAL_EMPTY && guangzhou.selected[2];
        for (int b = 21; b <= 25; b++) {
            LaneModel pair = LaneModel.read(asList(0,b,b), asList(255,b,255));
            assert pair.recommended == 1 && pair.selected[1] && !pair.selected[2];
            assert pair.special[0] == 0 && pair.special[1] == b && pair.special[2] == b;
            assert pair.available[1] == 0 && pair.directions[1] == 0 && pair.directions[2] == 0;
            assert LaneModel.read(asList(0,b), asList(255,b)).label.equals("最右侧");
            assert LaneModel.read(asList(0,b), asList(0,0)) == null;
            assert LaneModel.read(asList(0,b), asList(0,b == 25 ? 21 : b+1)) == null;
            assert LaneModel.read(asList(0,0), asList(0,b)) == null;
        }
        for (int b : asList(13,14)) {
            int mask = b == 13 ? LaneModel.STRAIGHT : LaneModel.LEFT | LaneModel.U_LEFT;
            LaneModel off = LaneModel.read(asList(b,0), asList(255,0));
            assert off.special[0] == LaneModel.LEFT_IN && !off.selected[0] && off.directions[0] == mask;
            for (int f : asList(b, b == 13 ? 0 : 11)) {
                LaneModel on = LaneModel.read(asList(b,0), asList(f,255));
                assert on.special[0] == LaneModel.LEFT_IN && on.selected[0] && on.directions[0] == mask;
            }
            assert LaneModel.read(asList(b,0), asList(3,0)) == null;
        }
        assert LaneModel.read(asList(15,0), asList(255,0)).special[0] == 0;
        assert LaneModel.read(asList(15,0), asList(15,0)) == null;
        assert LaneModel.read(asList(21,22), asList(255,255)) == null;
        LaneModel turn = LaneModel.read(asList(2, 0, 4), asList(255, 255, 3));
        assert turn.directions[0] == (LaneModel.LEFT | LaneModel.STRAIGHT);
        assert turn.available[2] == (LaneModel.RIGHT | LaneModel.STRAIGHT);
        assert turn.directions[2] == LaneModel.RIGHT && turn.label.equals("最右侧");
        assert LaneModel.read(five, asList(0,255,0,255,255)).label.equals("推荐 2 条");
        assert LaneModel.read(five, five).label.equals("全部车道");
        assert LaneModel.read(asList(0,0), asList((byte)-1,(byte)0)).recommended == 1;
        assert LaneModel.read(asList(0,0), asList(255,255)) == null;
        assert LaneModel.read(asList(0,0), asList(0)) == null;
        assert LaneModel.read(null, five) == null;
        assert LaneModel.read(five, null) == null;
        assert LaneModel.read(asList(0,0), asList(255,null)) == null;
        assert LaneModel.read(asList(0,0), asList(255,99)) == null;
        assert LaneModel.read(asList(0,0), asList(255,22)) == null;
        assert LaneModel.read(asList(0,0), asList(255,3)) == null;
        assert LaneModel.read(asList(0,0), asList(0,-5)) == null;
        assert LaneModel.read(asList(0), asList(0)) == null;
    }
}
