package com.autonavi.portable;

/**
 * Emulator fixture coordinates describe the centre of the third lane from
 * the left. These are synthetic lanes, not surveyed road geometry.
 */
final class LaneProjection {
    private static final double METRES = 111195.0, WIDTH = 3.6;
    private final double[] lon, lat;

    LaneProjection(double[] lon, double[] lat) {
        if (lon.length != lat.length || lat.length < 2) throw new IllegalArgumentException();
        this.lon = lon;
        this.lat = lat;
    }

    /** Signed cross-track offset from the nearest segment, positive to the right. */
    double match(double x, double y, int lanes) {
        if (lanes != 4 && lanes != 5) return Double.NaN;
        double best = 12 * 12, lane = Double.NaN;
        double scale = METRES * Math.cos(Math.toRadians(y));
        for (int i = 1; i < lon.length; i++) {
            double dx = (lon[i] - lon[i-1]) * scale, dy = (lat[i] - lat[i-1]) * METRES;
            double px = (x - lon[i-1]) * scale, py = (y - lat[i-1]) * METRES;
            double sq = dx * dx + dy * dy;
            if (sq < .01) continue;
            double t = Math.max(0, Math.min(1, (px * dx + py * dy) / sq));
            double rx = px - t * dx, ry = py - t * dy;
            double d = rx * rx + ry * ry;
            if (d >= best) continue;
            best = d;
            lane = 3 + (px * dy - py * dx) / (Math.sqrt(sq) * WIDTH);
        }
        return lane > .5 && lane < lanes + .5 ? lane : Double.NaN;
    }

    // Suppress the lane number while straddling a divider.
    static int number(double lane) {
        int n = (int) Math.round(lane);
        return Math.abs(lane - n) < .38 ? n : 0;
    }
}
