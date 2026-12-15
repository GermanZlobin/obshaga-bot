/** Short least-squares fit in display time, independent of capture rate. */
final class Aim {
    private final double[] t = new double[16], x = new double[16], base = new double[16];
    private int n;
    double speed, baseSpeed, position, target;
    private double hookNoise, roofNoise;
    private double amplitude = 196;
    private double driftMs = 170, scale = .76;
    private double lastMotion, lastOffset;

    void rememberDrop() {
        lastMotion = Math.max(-.16, Math.min(.16, baseSpeed));
        lastOffset = target - 295;
    }

    void correctLanding(double error) {
        // Learn the moving roof separately from the crane's input latency.
        double residual = Math.max(-24, Math.min(24, error));
        driftMs = Math.max(80, Math.min(360, driftMs - .06 * residual * lastMotion / .01));
        scale = Math.max(.68, Math.min(.92, scale - .04 * residual * lastOffset / 6400));
        System.out.printf("landing %.1f vx %.3f offset %.1f drift %.0f scale %.3f%n",
                error, lastMotion, lastOffset, driftMs, scale);
    }

    // A raw linear fit lags the crane as it accelerates towards the middle.
    // Fit its pendulum phase, expressed in equivalent px at the midpoint.
    private double phase(double px) {
        return amplitude * Math.asin(Math.max(-1, Math.min(1, (px - 295) / amplitude)));
    }

    double untilAligned() {
        double cap = 40;
        double drift = Math.max(-cap, Math.min(cap, baseSpeed * driftMs));
        double offset = target - 295;
        // When the roof lingers at an edge, bias the next room inward.
        // Fade out on a moving roof so normal passes retain their calibration.
        double pull = Math.min(7, Math.max(0, Math.abs(offset) - 115) * .09)
                * Math.max(0, 1 - Math.abs(baseSpeed) / .08);
        double destination = 295 + scale * offset + drift - Math.copySign(pull, offset);
        // Do not let phase() clamp an unreachable outer aim to the turning point.
        if (Math.abs(destination - 295) >= amplitude - 10) return Double.POSITIVE_INFINITY;
        return (phase(destination) - position) / speed;
    }

    void reset() { n = 0; }

    boolean precisePass() {
        // A short or noisy fit extrapolates poorly over the input delay.
        if (n < 4 || t[n-1] - t[0] < 64) return false;
        // With one frame missing, require a cleaner fit and a fully visible roof.
        if (n == 4) return Math.abs(target - 295) <= 120 &&
                hookNoise <= 1.6 && roofNoise <= 1.2;
        return hookNoise <= 2.8 && roofNoise <= 2;
    }

    boolean update(double now, double hook, double floor) {
        if (Math.abs(hook - 295) > amplitude && Math.abs(hook - 295) < 230)
            amplitude = Math.abs(hook - 295);
        hook = phase(hook);
        if (n > 0 && (now - t[n - 1] > 85 || t[n - 1] >= now ||
                Math.abs(hook - x[n - 1]) > 95 || Math.abs(floor - base[n - 1]) > 30)) reset();
        int remove = 0;
        while (remove < n && (now - t[remove] > 105 || n - remove == t.length)) remove++;
        if (remove > 0) {
            n -= remove;
            System.arraycopy(t, remove, t, 0, n);
            System.arraycopy(x, remove, x, 0, n);
            System.arraycopy(base, remove, base, 0, n);
        }
        t[n] = now;
        x[n] = hook;
        base[n++] = floor;
        if (n < 4 || now - t[0] < 48) return false;
        double meanT = 0, meanX = 0, meanBase = 0;
        for (int i = 0; i < n; i++) {
            meanT += t[i] / n;
            meanX += x[i] / n;
            meanBase += base[i] / n;
        }
        double tt = 0, tx = 0, tb = 0;
        for (int i = 0; i < n; i++) {
            double dt = t[i] - meanT;
            tt += dt * dt;
            tx += dt * x[i];
            tb += dt * base[i];
        }
        speed = tx / tt;
        baseSpeed = tb / tt;
        position = meanX + speed * (now - meanT);
        target = meanBase + baseSpeed * (now - meanT);
        hookNoise = roofNoise = 0;
        for (int i = 0; i < n; i++) {
            hookNoise = Math.max(hookNoise, Math.abs(x[i] - position - speed * (t[i] - now)));
            roofNoise = Math.max(roofNoise, Math.abs(base[i] - target - baseSpeed * (t[i] - now)));
        }
        if (hookNoise > 5 || roofNoise > 3) return false;
        return Math.abs(speed) > .095 && Math.abs(speed) < 2.5;
    }
}
