package com.autonavi.portable;

import java.util.List;

/** Ordinary route guidance. No part of LaneInfo identifies the vehicle's lane. */
final class LaneModel {
    static final int STRAIGHT = 1, LEFT = 2, RIGHT = 4, U_LEFT = 8, U_RIGHT = 16;
    // 特殊标记与方向位掩码分开，13、14 共用左侧收窄线。
    static final int LEFT_IN = 13, SPECIAL_BUS = 21, SPECIAL_EMPTY = 22,
            SPECIAL_VARIABLE = 23, SPECIAL_DEDICATED = 24, SPECIAL_TIDAL = 25;
    private static final int[] ACTIONS = {
        STRAIGHT, LEFT, STRAIGHT | LEFT, RIGHT, STRAIGHT | RIGHT, U_LEFT, LEFT | RIGHT,
        STRAIGHT | LEFT | RIGHT, U_RIGHT, STRAIGHT | U_LEFT, STRAIGHT | U_RIGHT,
        LEFT | U_LEFT, RIGHT | U_RIGHT, STRAIGHT, LEFT | U_LEFT, 0, STRAIGHT | LEFT | U_LEFT,
        RIGHT | U_LEFT, LEFT | RIGHT | U_LEFT, STRAIGHT | RIGHT | U_LEFT, LEFT | U_RIGHT
    };

    final int[] available, directions, special;
    final boolean[] selected;
    final int recommended;
    final String label;

    private LaneModel(int[] available, int[] directions, int[] special, boolean[] selected, int n) {
        this.available = available;
        this.directions = directions;
        this.special = special;
        this.selected = selected;
        recommended = n;
        int first = 0;
        while (!selected[first]) first++;
        int end = first;
        while (end < count() && selected[end]) end++;
        if (n == count()) label = "全部车道";
        else if (end - first != n) label = "推荐 " + n + " 条";
        else if (first == 0) label = n == 1 ? "最左侧" : "左侧 " + n + " 条";
        else if (end == count()) label = n == 1 ? "最右侧" : "右侧 " + n + " 条";
        else label = n == 1 ? "左起第 " + end + " 条" : "左起 " + (first + 1) + "–" + end + " 条";
    }

    int count() { return directions.length; }

    private static int code(Object value) {
        if (!(value instanceof Integer || value instanceof Short || value instanceof Byte)) return -2;
        int v = ((Number) value).intValue();
        return v == -1 ? 255 : v;
    }

    static LaneModel read(List<?> back, List<?> front) {
        if (back == null || front == null || back.size() != front.size()) return null;
        int count = back.size();
        if (count < 2 || count > 8) return null;
        int[] available = new int[count], directions = new int[count];
        int[] special = new int[count];
        boolean[] selected = new boolean[count];
        int n = 0;
        for (int i = 0; i < count; i++) {
            int b = code(back.get(i)), f = code(front.get(i));
            if (b < 0 || b > SPECIAL_TIDAL) return null;
            available[i] = directions[i] = b < ACTIONS.length ? ACTIONS[b] : 0;
            if (b == 13 || b == 14) special[i] = LEFT_IN;
            if (b >= SPECIAL_BUS) special[i] = b;
            if (f == 255) continue;
            if (b >= SPECIAL_BUS) {
                if (f != b) return null;
            } else {
                if (f < 0 || f >= ACTIONS.length || ACTIONS[f] == 0 ||
                        (ACTIONS[f] & directions[i]) != ACTIONS[f]) return null;
                directions[i] = ACTIONS[f];
            }
            selected[i] = true;
            n++;
        }
        return n == 0 ? null : new LaneModel(available, directions, special, selected, n);
    }
}
