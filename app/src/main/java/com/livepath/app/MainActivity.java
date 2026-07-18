package com.livepath.app;

import android.Manifest;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

public class MainActivity extends AppCompatActivity {

    public static final String PREFS = "livepath_prefs";
    public static final String KEY_HEIGHT_PERCENT = "height_percent";
    public static final String KEY_CAMERA_SOURCE = "camera_source"; // 0=auto 1=ultrawide 2=main

    private static final int REQ_CAMERA = 100;
    private static final int REQ_NOTIF = 101;

    private Button btnOverlayPermission, btnCameraPermission, btnStart, btnStop;
    private SeekBar seekHeight;
    private Spinner spinnerSource;
    private SharedPreferences prefs;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);

        btnOverlayPermission = findViewById(R.id.btnOverlayPermission);
        btnCameraPermission = findViewById(R.id.btnCameraPermission);
        btnStart = findViewById(R.id.btnStart);
        btnStop = findViewById(R.id.btnStop);
        seekHeight = findViewById(R.id.seekHeight);
        spinnerSource = findViewById(R.id.spinnerSource);

        String[] sources = new String[]{
                getString(R.string.source_auto),
                getString(R.string.source_ultrawide),
                getString(R.string.source_main)
        };
        ArrayAdapter<String> sourceAdapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, sources);
        sourceAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinnerSource.setAdapter(sourceAdapter);
        spinnerSource.setSelection(prefs.getInt(KEY_CAMERA_SOURCE, 0));

        seekHeight.setProgress(prefs.getInt(KEY_HEIGHT_PERCENT, 22));

        btnOverlayPermission.setOnClickListener(v -> requestOverlayPermission());
        btnCameraPermission.setOnClickListener(v -> requestCameraPermission());

        btnStart.setOnClickListener(v -> {
            if (!Settings.canDrawOverlays(this)) {
                Toast.makeText(this, "اول دسترسی نمایش روی برنامه‌ها را بده", Toast.LENGTH_LONG).show();
                requestOverlayPermission();
                return;
            }
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                Toast.makeText(this, "اول دسترسی دوربین را بده", Toast.LENGTH_LONG).show();
                requestCameraPermission();
                return;
            }
            saveSettings();
            if (Build.VERSION.SDK_INT >= 33 &&
                    ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                ActivityCompat.requestPermissions(this, new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIF);
            }
            Intent i = new Intent(this, OverlayService.class);
            ContextCompat.startForegroundService(this, i);
            Toast.makeText(this, "LivePath فعال شد", Toast.LENGTH_SHORT).show();
        });

        btnStop.setOnClickListener(v -> {
            stopService(new Intent(this, OverlayService.class));
            Toast.makeText(this, "متوقف شد", Toast.LENGTH_SHORT).show();
        });
    }

    private void saveSettings() {
        prefs.edit()
                .putInt(KEY_HEIGHT_PERCENT, seekHeight.getProgress() < 10 ? 10 : seekHeight.getProgress())
                .putInt(KEY_CAMERA_SOURCE, spinnerSource.getSelectedItemPosition())
                .apply();
    }

    private void requestOverlayPermission() {
        if (!Settings.canDrawOverlays(this)) {
            Intent intent = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName()));
            startActivity(intent);
        } else {
            Toast.makeText(this, "قبلاً داده شده ✓", Toast.LENGTH_SHORT).show();
        }
    }

    private void requestCameraPermission() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, new String[]{Manifest.permission.CAMERA}, REQ_CAMERA);
        } else {
            Toast.makeText(this, "قبلاً داده شده ✓", Toast.LENGTH_SHORT).show();
        }
    }
}
