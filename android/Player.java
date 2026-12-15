package local.tower.player;

import android.app.*;
import android.content.Intent;
import android.graphics.PixelFormat;
import android.hardware.display.*;
import android.media.Image;
import android.media.ImageReader;
import android.media.projection.*;
import android.os.*;
import android.util.*;
import android.view.WindowManager;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

public class Player extends Service implements Tower.GameScreen {
    private static final int HEIGHT = Screen.SONY ? 1378 : 1280;
    private final Semaphore frames = new Semaphore(0);
    private final DisplayMetrics metrics = new DisplayMetrics();
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile boolean stopped;
    private Thread worker;
    private MediaProjection projection;
    private ImageReader reader;
    private VirtualDisplay display;

    public IBinder onBind(Intent intent) { return null; }
    private Notification notice(String status) {
        PendingIntent stop = PendingIntent.getService(this, 0, new Intent(this, Player.class)
                .setAction("stop"), PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, "game")
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setContentTitle("Общага — игрок").setContentText(status)
                .addAction(new Notification.Action.Builder(null, "Остановить", stop).build())
                .setOngoing(true).build();
    }
    public int onStartCommand(Intent intent, int flags, int id) {
        if (intent == null || "stop".equals(intent.getAction())) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (worker != null) return START_NOT_STICKY;
        NotificationManager notifications = getSystemService(NotificationManager.class);
        notifications.createNotificationChannel(new NotificationChannel("game", "Игра",
                NotificationManager.IMPORTANCE_LOW));
        startForeground(1, notice("Откройте игру в Telegram"));
        getSystemService(WindowManager.class).getDefaultDisplay().getRealMetrics(metrics);
        if (metrics.widthPixels != (Screen.SONY ? 1096 : 1080)
                || metrics.heightPixels != (Screen.SONY ? 2560 : 2340)) {
            android.widget.Toast.makeText(this, "Неизвестный размер экрана", 1).show();
            stopSelf();
            return START_NOT_STICKY;
        }
        Intent capture = intent.getParcelableExtra("capture");
        projection = getSystemService(MediaProjectionManager.class)
                .getMediaProjection(Activity.RESULT_OK, capture);
        projection.registerCallback(new MediaProjection.Callback() {
            public void onStop() { stopSelf(); }
        }, main);
        String goal = intent.getStringExtra("goal");
        worker = new Thread(() -> {
            try {
                long deadline = SystemClock.elapsedRealtime() + 45000;
                while (Touch.current == null || !Touch.current.active()) {
                    if (SystemClock.elapsedRealtime() > deadline) return;
                    Thread.sleep(150);
                }
                requireTelegram();
                reader = ImageReader.newInstance(Screen.W, HEIGHT, PixelFormat.RGBA_8888, 3);
                reader.setOnImageAvailableListener(r -> frames.release(), main);
                display = projection.createVirtualDisplay("Tower", Screen.W, HEIGHT, metrics.densityDpi,
                        DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, reader.getSurface(), null, main);
                if (display == null) throw new IllegalStateException("Нет изображения");
                notifications.notify(1, notice("Игра до " + goal + " очков"));
                new Tower(this, new String[]{"--goal", goal, "--lead", Screen.SONY ? "98" : "96"}).play();
            } catch (Exception e) {
                if (!stopped) Log.e("Tower", "Остановка", e);
            } finally {
                if (display != null) display.release();
                if (reader != null) reader.close();
                stopSelf();
            }
        }, "game");
        worker.start();
        return START_NOT_STICKY;
    }
    public void requireTelegram() {
        // System dialogs (USB, permissions) briefly cover the game: wait them out.
        long deadline = SystemClock.elapsedRealtime() + 15000;
        while (!stopped) {
            Touch touch = Touch.current;
            if (touch != null && touch.active()) return;
            if (SystemClock.elapsedRealtime() > deadline) break;
            try {
                Thread.sleep(120);
            } catch (InterruptedException e) {
                throw new IllegalStateException("Остановлено");
            }
        }
        throw new IllegalStateException("Игра закрыта");
    }
    public Image next() throws Exception {
        while (frames.tryAcquire(3, TimeUnit.SECONDS)) {
            requireTelegram();
            frames.drainPermits();
            Image image = reader.acquireLatestImage();
            if (image != null) return image;
        }
        throw new IllegalStateException("Нет кадров");
    }
    public void tap(float x, float y, int duration) throws Exception {
        requireTelegram();
        Touch.current.press(x * metrics.widthPixels / Screen.W,
                (y + (Screen.SONY ? 102 : 0)) * metrics.heightPixels / HEIGHT, duration);
        Thread.sleep(duration);
    }
    public void onDestroy() {
        stopped = true;
        if (worker != null) worker.interrupt();
        if (projection != null) projection.stop();
        stopForeground(true);
        super.onDestroy();
    }
}
