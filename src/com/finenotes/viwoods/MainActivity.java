package com.finenotes.viwoods;

import android.app.Activity;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Starts the companion and shows what it is doing. */
public final class MainActivity extends Activity {
    private TextView status;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable refresh = this::refresh;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(48, 48, 48, 48);
        root.setBackgroundColor(Color.WHITE);

        TextView title = new TextView(this);
        title.setText("FineNotes Viwoods Companion");
        title.setTextSize(24f);
        title.setTextColor(Color.BLACK);
        root.addView(title);

        TextView about = new TextView(this);
        about.setText("Gives FineNotes in Obsidian native-speed ink on this Viwoods tablet: "
                + "Viwoods' own fast-ink engine draws each stroke at once, and FineNotes' ink "
                + "takes its place a moment later. It starts with the tablet and runs in the "
                + "background; it draws only while Obsidian is open and FineNotes asks it to.");
        about.setTextColor(Color.DKGRAY);
        about.setPadding(0, 24, 0, 24);
        root.addView(about);

        LinearLayout buttons = new LinearLayout(this);
        Button start = new Button(this);
        start.setText("Start");
        start.setOnClickListener(v -> CompanionService.start(this));
        Button stop = new Button(this);
        stop.setText("Stop");
        stop.setOnClickListener(v -> CompanionService.stop(this));
        buttons.addView(start);
        buttons.addView(stop);
        root.addView(buttons);

        status = new TextView(this);
        status.setTextColor(Color.BLACK);
        status.setTypeface(android.graphics.Typeface.MONOSPACE);
        status.setPadding(0, 24, 0, 0);
        root.addView(status);
        setContentView(root);

        CompanionService.start(this);
    }

    @Override
    protected void onResume() {
        super.onResume();
        handler.post(refresh);
    }

    @Override
    protected void onPause() {
        handler.removeCallbacks(refresh);
        super.onPause();
    }

    private void refresh() {
        CompanionService s = CompanionService.running;
        status.setText(s == null ? "Stopped." : "Running, version " + CompanionService.version(this)
                + ", 127.0.0.1:" + ControlServer.PORT + "\n" + s.ink.statusJson().replace(",\"", ",\n\""));
        handler.postDelayed(refresh, 1000);
    }
}
