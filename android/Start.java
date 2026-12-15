package local.tower.player;

import android.app.Activity;
import android.content.Intent;
import android.media.projection.MediaProjectionManager;
import android.os.Bundle;
import android.provider.Settings;
import android.widget.*;

public class Start extends Activity {
    private EditText goal;
    private Button start;

    public void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        int pad = Math.round(24 * getResources().getDisplayMetrics().density);
        panel.setPadding(pad, pad*2, pad, pad);
        TextView info = new TextView(this);
        info.setTextSize(18);
        info.setText("Общага — игрок\n\n1. Включите «Общага — игрок» в специальных возможностях для касаний в игре.\n\n2. Укажите цель и разрешите захват экрана. Кадры обрабатываются на телефоне и не сохраняются.\n\n3. Вернитесь в игру через список недавних приложений в течение 45 секунд. Остановить можно из уведомления.\n\nЦель партии:");
        panel.addView(info);
        goal = new EditText(this);
        goal.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        goal.setText(Screen.SONY ? "1151735" : "1201085");
        panel.addView(goal);
        start = new Button(this);
        start.setOnClickListener(v -> {
            if (Touch.current == null) {
                startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
                return;
            }
            if (!goal.getText().toString().matches("[1-9][0-9]{0,6}")) {
                goal.setError("От 1 до 9 999 999");
                return;
            }
            startActivityForResult(getSystemService(MediaProjectionManager.class).createScreenCaptureIntent(), 1);
        });
        panel.addView(start);
        Button stop = new Button(this);
        stop.setText("Остановить");
        stop.setOnClickListener(v -> stopService(new Intent(this, Player.class)));
        panel.addView(stop);
        setContentView(panel);
    }
    protected void onResume() {
        super.onResume();
        start.setText(Touch.current == null ? "Специальные возможности" : "Запустить");
    }
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == 1 && result == RESULT_OK && data != null) {
            startForegroundService(new Intent(this, Player.class).putExtra("capture", data)
                    .putExtra("goal", goal.getText().toString()));
            finish();
        }
    }
}
