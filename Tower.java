import android.media.Image;
import android.os.Looper;

import java.util.Locale;
import java.util.Random;

/** One foreground game session. Never opens Telegram or replays a failed round. */
public final class Tower {
    private static final int DROP_RADIUS = 225;
    private final Random random = new Random();
    private final Aim aim = new Aim();
    interface GameScreen {
        Image next() throws Exception;
        void requireTelegram() throws Exception;
        void tap(float x, float y, int duration) throws Exception;
    }
    private final GameScreen screen;
    private int goal, limit;
    private double lead = 108;
    // Choose once per room, not once per frame of the same swing.
    private double timingOffset = nextOffset();

    private double nextOffset() {
        // Imperceptible human variance on Sony; too small to sway the tower.
        return Screen.SONY ? random.nextInt(7) - 3 : 0;
    }
    private double previousSpeed, previousOffset;
    private boolean feedback;
    private double breakUntil, nextBreakAt, lastWaitLog;
    private double lastCentered, lastHint;
    private int score = -1, candidate = -1, repeats, drops, unconfirmed;
    private double lastRead, lastDrop, lastSeen, nextDrop;

    Tower(GameScreen screen, String[] args) {
        this.screen = screen;
        for (int i = 0; i < args.length; i += 2) {
            int value = Integer.parseInt(args[i+1]);
            if (value <= 0) throw new IllegalArgumentException("Требуется положительное значение.");
            switch (args[i]) {
                case "--taps": limit = value; break;
                case "--goal": goal = value; break;
                case "--lead": lead = value; break;
                default: throw new IllegalArgumentException(args[i]);
            }
        }
        if (lead < 35 || lead > 180) throw new IllegalArgumentException("Упреждение: 35–180 мс.");
        if (goal > 9_999_999) throw new IllegalArgumentException("Слишком большая цель.");
    }

    private static double clock() {
        return System.nanoTime() / 1e6;
    }

    private void updateScore(Screen.Pixels p, double now) {
        if (now - lastRead < 60 || now - lastDrop < 330) return;
        lastRead = now;
        int value = Score.read(p);
        if (value != candidate) {
            candidate = value;
            repeats = 1;
            return;
        }
        repeats++;
        if (value < 0 || repeats < 2) return;
        // OCR glitches are transient. A persistent large jump in either
        // direction is a penalty or a manually restarted round, not a misread.
        if (score >= 0 && Math.abs(value - score) > 300 * (unconfirmed+1) && repeats < 10) return;
        // A penalty can lower the counter. Verify it longer than a normal gain.
        if (value < score && repeats < 5) return;
        if (value != score) {
            if (score >= 0 && value < score - 1000) {
                aim.reset();
                feedback = false;
                nextDrop = now + 400;
                System.out.printf("Смена счёта: %d → %d%n", score, value);
            }
            score = value;
            unconfirmed = 0;
            System.out.printf("Счёт %d · сбросов %d · упреждение %.0f мс%n", score, drops, lead);
        }
    }

    private void adjust(Screen.Pixels p, Vision.Block base) {
        double error = Vision.landingError(p, base.y);
        if (!Double.isFinite(error) || Math.abs(error) > 85) return;
        feedback = false;
        if (Math.abs(previousSpeed) > .65) aim.correctLanding(error);
        // A miss in the direction of motion means the release was too late.
        // Limit how far a single missed display frame can shift later releases.
        double cap = Screen.SONY ? 4 : 1.5;
        double correction = Math.max(-cap, Math.min(cap, .17 * (error / previousSpeed - previousOffset)));
        lead = Math.max(50, Math.min(155, lead + correction));
        if (Screen.SONY) System.out.printf("landing %.1f vx %.3f lead %.0f%n", error, previousSpeed, lead);
    }

    private void drop(double frameTime) throws Exception {
        double age = clock() - frameTime;
        if (age < 0 || age > 38) return;
        double wait = aim.untilAligned() - lead - age + timingOffset;
        if (!Screen.SONY) {
            // Use both halves of the sweep, including consecutive outer drops.
            double offset = aim.target - 295;
            double projected = offset + Math.max(-35, Math.min(35, aim.baseSpeed * 250));
            if (Math.abs(offset) > DROP_RADIUS || Math.abs(projected) > DROP_RADIUS) return;
            // Avoid adding momentum to a departing roof. Allow a recovery
            // pass if the tower stays on one side for several swings.
            if (Math.abs(projected) > 115 && offset * aim.baseSpeed > 0 &&
                    Math.abs(aim.baseSpeed) > .015 && frameTime - lastDrop < 3500) return;
            if (!aim.precisePass() || age > 28 || wait < -1) return;
        }
        if (wait < -11 || wait > (Screen.SONY ? 28 : 33)) return;
        if (wait > 1) Thread.sleep(Math.round(wait));
        double now = clock();
        if (now - frameTime > age + 35) return;
        // Check actual wake-up time, not just the intended sleep duration.
        if (!Screen.SONY && now - frameTime - age - wait > 1.5) return;
        lastDrop = now;
        previousSpeed = aim.speed;
        previousOffset = timingOffset;
        aim.rememberDrop();
        feedback = true;
        nextDrop = lastDrop + (Screen.SONY ? 415 + random.nextInt(40) : 360);
        if (Screen.SONY) {
            // Human-like surface: varied touch point, hold and cadence, while the
            // landing itself stays centred so the tower never sways.
            int hold = 48 + random.nextInt(16);
            screen.tap(314 + random.nextInt(132), 772 + random.nextInt(179), hold);
        } else {
            screen.tap(380, 861, 55);
        }
        System.out.printf("tap %d at %.1f base %.1f speed %.3f age %.2f%n",
                drops+1, aim.position, aim.target, aim.speed, lastDrop-frameTime);
        aim.reset();
        timingOffset = nextOffset();
        drops++;
        unconfirmed++;
        candidate = -1;
    }

    void play() throws Exception {
        boolean watch = goal == 0 && limit == 0;
        double start = clock(), board = -1, lastReport = start;
        lastCentered = start;
        nextDrop = start + 400;
        lastSeen = lastDrop = start;
        nextBreakAt = start + (18 + random.nextInt(13)) * 60000.0;
        int contacts = 0, boardY = -1;
        boolean started = false;
        while (true) {
            Image image = screen.next();
            if (image == null) {
                double idle = clock();
                if (idle - lastSeen > 10000 && idle - lastWaitLog > 60000) {
                    lastWaitLog = idle;
                    System.out.println("Ожидание: экран статичен, кадров нет. " +
                            "Начните новую партию вручную — подхвачу.");
                }
                continue;
            }
            try (image) {
                double now = image.getTimestamp() * 1e-6;
                Screen.Pixels p = new Screen.Pixels(image);
                // Between rounds the process stays alive and waits: the round
                // restart stays manual, a watchdog keeps the process running.
                if (now - lastDrop > 5 * 60_000 && now - lastSeen < 10000) {
                    System.out.println("Пауза: за 5 минут не найден момент для сброса.");
                    return;
                }
                if (watch && now - start > 6500) {
                    System.out.printf("Наблюдение: %d кадров с крюком и опорой. Касаний нет.%n", contacts);
                    return;
                }
                if (!Vision.playing(p)) {
                    aim.reset();
                    if (now - lastSeen > 10000 && now - lastWaitLog > 60000) {
                        lastWaitLog = now;
                        System.out.println("Ожидание: партия не видна. Начните новую вручную — подхвачу.");
                    }
                    int buttonY = watch ? -1 : Vision.bulletin(p);
                    if (buttonY > 0) {
                        if (board < 0 || boardY != buttonY) board = now;
                        boardY = buttonY;
                        if (now - board > 1050) {
                            screen.requireTelegram();
                            screen.tap(303, boardY, 58);
                            System.out.println("Доска объявлений: забрать баллы и продолжить.");
                            board = -1;
                            nextDrop = now + 650;
                            Thread.sleep(400);
                        }
                    } else board = -1;
                    continue;
                }
                board = -1;
                if (now - lastSeen > 10000) {
                    // A new round was started manually while we waited.
                    score = -1; candidate = -1; repeats = 0; unconfirmed = 0;
                    started = false; breakUntil = 0;
                    nextBreakAt = now + (18 + random.nextInt(13)) * 60000.0;
                    aim.reset();
                    nextDrop = now + 600;
                    System.out.println("Новая партия: игра снова видна, продолжаю.");
                }
                // The game is live even while the roof swings off screen.
                lastSeen = now;
                updateScore(p, now);
                if (Screen.SONY) {
                    // Human session rhythm: periodic rests; the tower is safe idle.
                    if (breakUntil > 0) {
                        if (now < breakUntil) continue;
                        breakUntil = 0;
                        nextBreakAt = now + (18 + random.nextInt(13)) * 60000.0;
                    } else if (now >= nextBreakAt) {
                        breakUntil = now + (2 + random.nextInt(3)) * 60000.0;
                        System.out.println("Перерыв: отдыхаю, как человек.");
                        continue;
                    }
                }
                if (goal > 0 && score >= goal) {
                    System.out.println("Цель достигнута. Завершите партию вручную.");
                    return;
                }
                if (limit > 0 && drops >= limit) {
                    if (unconfirmed == 0 || now - lastDrop > 2000) {
                        System.out.println("Достигнут лимит сбросов.");
                        return;
                    }
                    continue;
                }
                if (!started && !watch && score == 0 && Vision.startPrompt(p)) {
                    screen.tap(305,655,62);
                    started = true;
                    nextDrop = now + 500;
                    Thread.sleep(240);
                    continue;
                }

                Vision.Block hook = Vision.hook(p);
                // The roof can swing completely off screen. Keep waiting while
                // the live game is recognisable, but never aim without a roof.
                // A stable reading still indicates live play after a score decrease.
                if (hook != null && candidate >= 0 && repeats >= 2)
                    lastSeen = now;
                Vision.Block base = hook == null ? null : Vision.base(p, hook);
                if (base == null) {
                    aim.reset();
                    continue;
                }
                lastSeen = now;
                if (Math.abs(base.x - 295) <= 150) lastCentered = now;
                else if (now - lastCentered > 20000 && now - lastHint > 60000) {
                    lastHint = now;
                    System.out.println("Крыша у края: жду подходящий проход крюка.");
                }
                // Start tracking before the incoming roof reaches the drop zone.
                if (Math.abs(base.x - 295) > (Screen.SONY ? 145 : DROP_RADIUS + 20)) {
                    aim.reset();
                    continue;
                }
                contacts++;
                if (now - lastReport > 1800) {
                    lastReport = now;
                    screen.requireTelegram();
                    System.out.printf("Крюк %.0f · опора %.0f · счёт %d%n", hook.x, base.x, score);
                }
                double roofY = Screen.SONY ? 602 : 664;
                if (feedback && now-lastDrop > (Screen.SONY ? 570 : 460) &&
                        (Screen.SONY || Math.abs(base.y - roofY) < 15)) adjust(p, base);
                if (!aim.update(now, hook.x, base.x) || watch || now < nextDrop) continue;
                if (!Screen.SONY && now-lastDrop < 500 &&
                        (unconfirmed > 0 || Math.abs(base.y - roofY) > 15)) continue;
                // Three misses in a row must not deadlock the bot: if the
                // counter stayed silent for 4 s, allow drops again.
                if (unconfirmed >= 3 && now - lastDrop > 4000) unconfirmed = 0;
                if (goal > 0 && (score < 0 || unconfirmed >= 3 ||
                        (unconfirmed > 0 && goal - score <= 1000))) continue;
                if (Screen.SONY && random.nextInt(100) < 12) {
                    // Occasional hesitation, like a person deciding when to drop.
                    nextDrop = now + 300 + random.nextInt(1500);
                    continue;
                }
                drop(now);
            }
        }
    }

    public static void main(String[] args) {
        try {
            Locale.setDefault(Locale.ROOT);
            Looper.prepareMainLooper();
            try (Screen screen = new Screen()) {
                new Tower(screen, args).play();
            }
            System.exit(0);
        } catch (Exception e) {
            e.printStackTrace();
            System.exit(1);
        }
    }
}
