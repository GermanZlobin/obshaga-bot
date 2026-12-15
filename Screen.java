import android.app.ActivityManager;
import android.graphics.Bitmap;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.media.Image;
import android.media.ImageReader;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.InputEvent;
import android.view.MotionEvent;
import android.view.Surface;

import java.io.FileOutputStream;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.util.List;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/** Android 10 shell process. The mirror exists only while this process runs. */
final class Screen implements AutoCloseable, Tower.GameScreen {
    static final int W = 590, H = 1280;
    static final boolean SONY = "XQ-BC72".equals(android.os.Build.MODEL);
    private static final int DEVICE_W = SONY ? 1096 : 1080, DEVICE_H = SONY ? 2560 : 2340;
    private static final int FRAME_H = SONY ? 1378 : H;
    private final Class<?> sc = Class.forName("android.view.SurfaceControl");
    private final IBinder display;
    private final HandlerThread worker = new HandlerThread("frames");
    private final Semaphore ready = new Semaphore(0);
    private final ImageReader reader = ImageReader.newInstance(W, FRAME_H, PixelFormat.RGBA_8888, 3);
    private final Class<?> manager = Class.forName("android.hardware.input.InputManager");
    private final Object input = manager.getMethod("getInstance").invoke(null);
    private final Method inject = manager.getMethod("injectInputEvent", InputEvent.class, int.class);
    private final Class<?> taskManager = Class.forName(SONY ? "android.app.ActivityTaskManager" : "android.app.IActivityManager");
    private final Object service = SONY ? taskManager.getMethod("getInstance").invoke(null)
            : ActivityManager.class.getMethod("getService").invoke(null);
    private final Method tasks = taskManager.getMethod("getTasks", int.class);

    Screen() throws Exception {
        if (android.os.Build.VERSION.SDK_INT != (SONY ? 31 : 29))
            throw new IllegalStateException("Неизвестная версия Android.");
        requireTelegram();
        worker.start();
        reader.setOnImageAvailableListener(r -> ready.release(), new Handler(worker.getLooper()));
        display = (IBinder) sc.getMethod("createDisplay", String.class, boolean.class)
                .invoke(null, "Obshaga", false);
        sc.getMethod("openTransaction").invoke(null);
        try {
            sc.getMethod("setDisplaySurface", IBinder.class, Surface.class)
                    .invoke(null, display, reader.getSurface());
            sc.getMethod("setDisplayLayerStack", IBinder.class, int.class).invoke(null, display, 0);
            sc.getMethod("setDisplayProjection", IBinder.class, int.class, Rect.class, Rect.class)
                    .invoke(null, display, 0, new Rect(0, 0, DEVICE_W, DEVICE_H), new Rect(0, 0, W, FRAME_H));
        } finally {
            sc.getMethod("closeTransaction").invoke(null);
        }
    }

    public void requireTelegram() throws Exception {
        List<?> recent = (List<?>) tasks.invoke(service, 1);
        ActivityManager.RunningTaskInfo top = (ActivityManager.RunningTaskInfo) recent.get(0);
        if (top.topActivity == null || !"org.telegram.messenger".equals(top.topActivity.getPackageName()))
            throw new IllegalStateException("На переднем плане нет Telegram.");
    }

    public Image next() throws Exception {
        while (ready.tryAcquire(3, TimeUnit.SECONDS)) {
            ready.drainPermits();
            Image image = reader.acquireLatestImage();
            if (image != null) return image;
        }
        // A static screen (bulletin, round end) produces no frames: wait,
        // do not kill the session.
        return null;
    }

    private void send(long start, int action, float x, float y) throws Exception {
        MotionEvent event = MotionEvent.obtain(start, SystemClock.uptimeMillis(), action,
                x * DEVICE_W / W, (y + (SONY ? 102 : 0)) * DEVICE_H / FRAME_H, 0);
        event.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        try {
            if (!(boolean) inject.invoke(input, event, 0))
                throw new IllegalStateException("Касание отклонено MIUI.");
        } finally {
            event.recycle();
        }
    }

    public void tap(float x, float y, int duration) throws Exception {
        requireTelegram();
        long start = SystemClock.uptimeMillis();
        send(start, MotionEvent.ACTION_DOWN, x, y);
        try {
            Thread.sleep(duration);
        } finally {
            send(start, MotionEvent.ACTION_UP, x, y);
        }
    }

    public void close() throws Exception {
        worker.quitSafely();
        reader.close();
        sc.getMethod("destroyDisplay", IBinder.class).invoke(null, display);
    }

    static final class Pixels {
        private static final int[] MIUI = new int[256];
        static {
            for (int i = 0; i < 256; i++) MIUI[i] = Math.min(255, (i * 255 + 102) / 205);
        }
        private final boolean dimmed;
        private final ByteBuffer data;
        private final int stride;

        Pixels(Image frame) {
            Image.Plane plane = frame.getPlanes()[0];
            data = plane.getBuffer();
            stride = plane.getRowStride();
            if (plane.getPixelStride() != 4) throw new IllegalStateException("Ожидался RGBA.");
            // The sky changes with altitude. Calibrate on the white HUD alone.
            dimmed = !SONY && dimBadge(50) && dimBadge(80) && dimBadge(114);
        }

        private boolean dimBadge(int x) {
            int i = index(x, 187);
            return near205(i) && near205(i+1) && near205(i+2);
        }

        private boolean near205(int i) { return Math.abs((data.get(i) & 255) - 205) <= 2; }
        private int channel(int i) {
            int value = data.get(i) & 255;
            return dimmed ? MIUI[value] : value;
        }

        // HUD anchored at top, tower at bottom, dialogs at screen centre.
        int offset;
        boolean field;
        private int index(int x, int y) {
            int row = SONY ? (!field && y < 222 ? y-13 : Math.min(FRAME_H-1, y+102+offset)) : y;
            return row * stride + x * 4;
        }
        int red(int x, int y) { return channel(index(x,y)); }
        int green(int x, int y) { return channel(index(x,y)+1); }
        int blue(int x, int y) { return channel(index(x,y)+2); }

        void save(String path, int top, int bottom) throws Exception {
            Bitmap b = Bitmap.createBitmap(stride / 4, FRAME_H, Bitmap.Config.ARGB_8888);
            b.copyPixelsFromBuffer(data.duplicate());
            try (FileOutputStream out = new FileOutputStream(path)) {
                Bitmap.createBitmap(b, 0, top, W, bottom - top).compress(Bitmap.CompressFormat.PNG, 100, out);
            }
        }
    }
}
