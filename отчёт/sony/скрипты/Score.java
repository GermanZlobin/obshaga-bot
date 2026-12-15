final class Score {
    private static final int[] WIDTH = {15, 8, 13, 13, 16, 13, 15, 14, 14, 15};

    // Binary 7x9 digit signatures. Several subpixel alignments occur in the HUD.
    private static final long[][] DIGITS = {
        {0x3cfd9f1c3c79ff3cL, 0x3eff8f1e3c78df1cL, 0x1e7fcf1e1c6cdf9eL},
        {0x7ffe3c78f1e3c78fL, 0x7ffe1c3870e1c387L, 0x7ffe7cf9f3e7cf9fL},
        {0x3efc1830e38e3fffL, 0x3efe8c38e38e1fbfL},
        {0x7efc30e1e0d1ff7cL, 0x3f7e3860f068ffbeL, 0x7efc38e1e060ffbeL},
        {0xe3861b76fffc306L},
        {0x3e7cc1e3e0e1ff7cL, 0x3f7ec1f3f060ffbeL},
        {0x1f7dc377fe78df9eL, 0x3efd83e7ecd8ff3cL, 0x3e7d83f7ec78ff3eL},
        {0x7fff8c3061830e18L, 0x7fff9830e1870c18L},
        {0x3efd9ff7ecf8ffbeL, 0x3eff8ffffc78ffbeL},
        {0x3cfd9f3ff361bf7cL, 0x3eff8f9bf361df3cL}
    };

    private static boolean ink(Screen.Pixels p, int x, int y) {
        return p.red(x, y) < 125 && p.green(x,y) > 100 && p.blue(x, y) > 208;
    }

    static String sample(Screen.Pixels p) {
        StringBuilder result = new StringBuilder();
        for (int x = 44; x < 215; x++) {
            int column = 0;
            for (int y = 192; y < 210; y++) column = 2*column + (ink(p,x,y) ? 1 : 0);
            if (p.red(x,185) < 220) break;
            result.append(Integer.toString(column, 36)).append(',');
        }
        return result.toString();
    }

    static int read(Screen.Pixels p) {
        int[] columns = new int[175];
        int n = 0;
        for (int x = 41; x < 216; x++) {
            if (p.red(x, 185) < 220) break;
            int bits = 0;
            for (int y = 192; y < 210; y++) bits = 2*bits + (ink(p,x,y) ? 1 : 0);
            columns[n++] = bits;
        }
        return recognize(columns, n);
    }

    // Try possible cuts through touching digits and retain the best whole reading.
    static int recognize(int[] columns, int n) {
        while (n > 0 && columns[n-1] == 0) n--;
        if (n == 0) return -1;
        int[] values = new int[n+1], cost = new int[n+1];
        java.util.Arrays.fill(cost, 10000);
        cost[0] = 0;
        for (int l = 0; l < n; l++) {
            if (cost[l] >= 10000) continue;
            if (columns[l] == 0) {
                cost[l+1] = cost[l];
                values[l+1] = values[l];
                continue;
            }
            for (int w = 6; w <= 18 && l+w <= n; w++) {
                if (columns[l+w-1] == 0) continue;
                long code = 0;
                for (int y = 0; y < 9; y++)
                    for (int x = 0; x < 7; x++) {
                        int bits = columns[l + ((x*2+1)*w)/14];
                        code = (code << 1) | (((bits >> (16-2*y)) & 3) == 0 ? 0 : 1);
                    }
                for (int i = 0; i < 10; i++) {
                    if (Math.abs(w - WIDTH[i]) > 2 || (i == 0 && values[l] == 0 && l+w < n)) continue;
                    for (long glyph : DIGITS[i]) {
                        int mismatch = Long.bitCount(glyph ^ code);
                        if (mismatch > 11) continue;
                        int next = cost[l] + mismatch + 2 * Math.abs(w - WIDTH[i]) + 2;
                        if (next < cost[l+w] && values[l] < 1_000_000) {
                            cost[l+w] = next;
                            values[l+w] = values[l] * 10 + i;
                        }
                    }
                }
            }
        }
        return cost[n] < 10000 && values[n] % 5 == 0 ? values[n] : -1;
    }
}
