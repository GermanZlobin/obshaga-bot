/** Coordinates in the 590 x 1280 mirror of the Redmi Note 8 Pro. */
final class Vision {
    static final class Block {
        final double x;
        final int y, width;

        Block(double x, int y, int width) {
            this.x = x;
            this.y = y;
            this.width = width;
        }
    }

    static boolean playing(Screen.Pixels p) {
        // White counter, blue digits, sky on both sides, Telegram mini-app header.
        if (p.red(114,187) < 225 || p.green(114,187) < 225 || p.blue(114,187) < 225)
            return false;
        int white = 0, blue = 0, sky = 0, ink = 0;
        for (int y = 182; y < 221; y += 3) {
            for (int x = 42; x < 126; x += 3) {
                if (p.red(x, y) > 235 && p.green(x, y) > 235 && p.blue(x, y) > 235) white++;
                if (p.red(x, y) < 130 && p.green(x, y) > 95 && p.blue(x, y) > 210) blue++;
            }
        }
        for (int y = 81; y < 105; y += 2)
            for (int x = 109; x < 414; x += 3)
                if (p.red(x, y) < 65 || p.red(x, y) > 225) ink++;
        for (int x = 0; x < Screen.W; x += 5)
            if (p.blue(x, 161) > 207 && p.red(x, 161) < 196) sky++;
        return white >= 185 && blue >= 3 && sky > 80 && ink > 60 && ink < 560;
    }

    static int bulletin(Screen.Pixels p) {
        // An extra survey button moves the board up and the continue button down.
        int offset = Screen.SONY ? -57 : 0;
        p.offset = offset;
        try {
            if (continueButton(p, 43)) return 1099 + offset;
            return continueButton(p, 0) ? 1056 + offset : -1;
        } finally {
            p.offset = 0;
        }
    }

    private static boolean continueButton(Screen.Pixels p, int shift) {
        if (p.blue(50, 485-shift) > 202 || p.blue(90, 575-shift) > 120 || p.red(90, 575-shift) < 175 ||
                p.blue(540, 815-shift) > 120 || p.red(540, 815-shift) < 175) return false;
        int cream = 0, outline = 0, ink = 0;
        for (int x = 155; x < 430; x += 4) {
            if (p.red(x,507-shift) > 230 && p.green(x,507-shift) > 200 && p.blue(x,507-shift) < 228) cream++;
            if (p.red(x,1022+shift) < 80 && p.blue(x,1022+shift) > 232 && p.red(x,1091+shift) < 80) outline++;
            for (int y = 1046+shift; y < 1067+shift; y += 2)
                if (p.red(x,y) < 100 && p.green(x,y) > 115 && p.blue(x,y) > 245) ink++;
        }
        return cream > 40 && outline > 50 && ink > 90 && p.red(70,1040+shift) > 240;
    }

    static boolean startPrompt(Screen.Pixels p) {
        int white = 0;
        int top = Screen.SONY ? 573 : 634;
        for (int y = top; y < top+33; y++)
            for (int x = 114; x < 470; x++)
                if (p.red(x,y) > 235 && p.green(x,y) > 235 && p.blue(x,y) > 235) white++;
        Block h = hook(p);
        return white > 2100 && h != null && h.y > 745 && Math.abs(h.x-295) < 3;
    }

    static Block hook(Screen.Pixels p) {
        p.field = true;
        try {
            return findHook(p);
        } finally {
            p.field = false;
        }
    }

    private static Block findHook(Screen.Pixels p) {
        // Look for the first small brass shape below a dark chain, above the room.
        int lo = 590, hi = 0, last = 0, count = 0;
        double mass = 0, moment = 0;
        for (int y = Screen.SONY ? 125 : 208; y < 808; y++) {
            for (int x = 32; x < 558; x += 2) {
                int r = p.red(x, y);
                if (r < 155 || p.blue(x, y) > 105) continue;
                int g = p.green(x, y);
                if (g < 95 || g > 200 || r < g + 18) continue;
                last = y;
                count++;
                // Subpixel centre: brass brightness weights each sampled column.
                int w = r - g;
                mass += w;
                moment += w * x;
                lo = Math.min(lo, x);
                hi = Math.max(hi, x);
            }
            if (count > 0 && y - last >= 3) {
                if (count >= 10 && hi - lo >= 6 && hi - lo <= 22) {
                    int chain = 0;
                    for (int cy = last - 42; cy <= last - 16; cy += 3)
                        for (int cx = lo - 5; cx <= hi + 5; cx++)
                            if (p.red(cx, cy) < 95 && p.green(cx, cy) < 105) chain++;
                    if (chain > 12) return new Block(moment / mass, last, hi - lo);
                }
                lo = 590;
                hi = count = 0;
                mass = moment = 0;
            }
        }
        return null;
    }

    static Block base(Screen.Pixels p, Block hook) {
        // A swaying roof can be sloped. Scan down each column from the sky,
        // rejecting isolated objects and the floors below the roof.
        int lo = Math.min(1065, hook.y + 300), hi = Math.min(1180, hook.y + 470);
        int best = 0, bx = 0, by = 0;
        int left = -1, last = -10, firstY = 0, lastY = 0, total = 0;
        for (int x = 3; x < Screen.W - 2; x += 2) {
            for (int y = lo; y < hi; y++) {
                if (!edge(p, x, y)) continue;
                if (x - last > 10 || Math.abs(y - lastY) > 8) {
                    left = x;
                    total = 0;
                    firstY = y;
                }
                last = x;
                lastY = y;
                total++;
                if (total >= 95 && x-left > best) {
                    best = x - left;
                    bx = left + x + 1;
                    by = (y + firstY) / 2;
                }
                break;
            }
        }
        // If one wall is off screen, the visible segment's midpoint is biased.
        // Infer the centre from the inner corner and the known room width.
        int normalRoof = Screen.SONY ? 602 : 664;
        if (best >= 200 && best < 320 && Math.abs(by - normalRoof) < 24) {
            int leftX = (bx - best - 1) / 2, rightX = leftX + best;
            if (leftX <= 5 && wall(p, rightX, by+40))
                return new Block(rightX - 160, by, 321);
            if (rightX >= Screen.W-5 && wall(p, leftX, by+40))
                return new Block(leftX + 160, by, 321);
        }
        if (best >= 290 && best < 375) {
            double a = middle(p, by + 6), b = middle(p, by + 14);
            double centre = Double.isFinite(a) && Double.isFinite(b) ? (a + b) / 2 : bx * .5;
            return new Block(centre, by, best);
        }
        // When a translucent bonus covers the edge, find both upright walls.
        int roof = hook.y < 295 ? normalRoof : hook.y + 395;
        double a = middle(p, roof+48), b = middle(p, roof+92);
        return Math.abs(a-b) < 10 ? new Block(a+(a-b), roof, 321) : null;
    }

    private static boolean wall(Screen.Pixels p, int x, int y) {
        for (int dx = -6; dx <= 6; dx++)
            if (edge(p, x+dx, y)) return true;
        return false;
    }

    static boolean edge(Screen.Pixels p, int x, int y) {
        return p.green(x,y) < 150 && (p.blue(x,y) < 232 || p.red(x,y) < 94);
    }

    static double middle(Screen.Pixels p, int y) {
        if (y >= Screen.H) return Double.NaN;
        int l = 0, r = Screen.W - 1;
        while (l < 325 && !edge(p, l, y)) l++;
        while (r > 264 && !edge(p, r, y)) r--;
        if (Math.abs((r-l)-321) > 7) return Double.NaN;
        // Interpolate the wall edges in the green channel for subpixel centres.
        double left = l, right = r + 1;
        if (l > 0) {
            int g0 = p.green(l-1, y), g1 = p.green(l, y);
            if (g0 - g1 > 20) left = l - 1 + (g0 - 150.0) / (g0 - g1);
        }
        if (r + 1 < Screen.W) {
            int g0 = p.green(r, y), g1 = p.green(r+1, y);
            if (g1 - g0 > 20) right = r + (150.0 - g0) / (g1 - g0);
        }
        return (left + right) / 2;
    }

    static double landingError(Screen.Pixels p, int roof) {
        double a = middle(p, roof+32), b = middle(p, roof+118);
        double c = middle(p, roof+185), d = middle(p, roof+271);
        return (a+b-c-d)/2 + ((b-a)+(d-c))*153/172;
    }
}
