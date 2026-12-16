package com.autonavi.portable;

import static java.util.Arrays.asList;
import java.util.List;

public class LaneModelTest {
    public static void main(String[] args) {
        // WGS84 fixture. The reference is the centre of lane 3, lanes count from the left.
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
        // Shenzhen G4 and Beihuan, actual ordinary LaneInfo callbacks on API 29.
        List<Integer> five = asList(0, 0, 0, 0, 0);
        LaneModel g4 = LaneModel.read(five, asList(0, 0, 0, 255, 255));
        assert g4.count() == 5 && g4.recommended == 3;
        assert g4.selected[2] && !g4.selected[3];
        assert g4.label.equals("左侧 3 条");
        LaneModel north = LaneModel.read(asList(0,0,0,0,3), asList(0,0,0,0,255));
        assert north.recommended == 4 && north.directions[4] == LaneModel.RIGHT;
        LaneModel empty = LaneModel.read(asList(0,0,0,22), asList(0,0,0,255));
        assert empty.count() == 4 && empty.directions[3] == 0 && !empty.selected[3];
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
