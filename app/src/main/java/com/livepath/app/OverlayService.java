package com.livepath.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Matrix;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.SurfaceTexture;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.util.DisplayMetrics;
import android.util.Size;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.TextureView;
import android.view.View;
import android.view.WindowManager;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;

import java.util.Arrays;

public class OverlayService extends Service {

    private static final String CHANNEL_ID = "livepath_channel";
    private static final int NOTIF_ID = 1;

    private WindowManager windowManager;
    private View stripView;
    private View controlsView;
    private WindowManager.LayoutParams stripParams;
    private WindowManager.LayoutParams controlsParams;

    private TextureView textureView;

    private CameraManager cameraManager;
    private CameraDevice cameraDevice;
    private CameraCaptureSession captureSession;
    private String cameraId;
    private Size previewSize;
    private int sensorOrientation = 90;

    private HandlerThread bgThread;
    private Handler bgHandler;

    private int screenHeightPx;
    private int screenWidthPx;

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        createNotificationChannel();
        startForeground(NOTIF_ID, buildNotification());

        windowManager = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
        cameraManager = (CameraManager) getSystemService(Context.CAMERA_SERVICE);

        DisplayMetrics dm = getResources().getDisplayMetrics();
        screenWidthPx = dm.widthPixels;
        screenHeightPx = dm.heightPixels;

        startBackgroundThread();
        addStripOverlay();
        addControlsOverlay();
    }

    // ---------- Notification ----------

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID, getString(R.string.notif_channel), NotificationManager.IMPORTANCE_LOW);
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) nm.createNotificationChannel(channel);
        }
    }

    private Notification buildNotification() {
        Intent openApp = new Intent(this, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(this, 0, openApp,
                PendingIntent.FLAG_IMMUTABLE);
        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle(getString(R.string.notif_title))
                .setContentText(getString(R.string.notif_text))
                .setSmallIcon(android.R.drawable.ic_menu_camera)
                .setContentIntent(pi)
                .setOngoing(true)
                .build();
    }

    // ---------- Overlay windows ----------

    private int getHeightPercent() {
        SharedPreferences prefs = getSharedPreferences(MainActivity.PREFS, MODE_PRIVATE);
        return prefs.getInt(MainActivity.KEY_HEIGHT_PERCENT, 22);
    }

    private int getCameraSourcePref() {
        SharedPreferences prefs = getSharedPreferences(MainActivity.PREFS, MODE_PRIVATE);
        return prefs.getInt(MainActivity.KEY_CAMERA_SOURCE, 0);
    }

    private void addStripOverlay() {
        stripView = LayoutInflater.from(this).inflate(R.layout.overlay_camera_strip, null);
        textureView = stripView.findViewById(R.id.textureView);

        int type = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;

        int stripHeight = (int) (screenHeightPx * (getHeightPercent() / 100f));

        stripParams = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                stripHeight,
                type,
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        stripParams.gravity = Gravity.TOP | Gravity.START;
        stripParams.x = 0;
        stripParams.y = 0;

        windowManager.addView(stripView, stripParams);

        textureView.setSurfaceTextureListener(surfaceTextureListener);
    }

    private void addControlsOverlay() {
        controlsView = LayoutInflater.from(this).inflate(R.layout.overlay_controls, null);

        int type = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;

        controlsParams = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        controlsParams.gravity = Gravity.TOP | Gravity.END;
        controlsParams.x = 12;
        controlsParams.y = 12;

        windowManager.addView(controlsView, controlsParams);

        View closeBtn = controlsView.findViewById(R.id.handleClose);
        closeBtn.setOnClickListener(v -> stopSelf());

        View dragHandle = controlsView.findViewById(R.id.handleDrag);
        dragHandle.setOnTouchListener(new View.OnTouchListener() {
            int startStripHeight;
            float startTouchY;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                switch (event.getAction()) {
                    case MotionEvent.ACTION_DOWN:
                        startStripHeight = stripParams.height;
                        startTouchY = event.getRawY();
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        float delta = event.getRawY() - startTouchY;
                        int newHeight = (int) (startStripHeight + delta);
                        int minH = (int) (screenHeightPx * 0.10f);
                        int maxH = (int) (screenHeightPx * 0.40f);
                        newHeight = Math.max(minH, Math.min(maxH, newHeight));
                        stripParams.height = newHeight;
                        windowManager.updateViewLayout(stripView, stripParams);
                        controlsParams.y = 12 + newHeight - 40;
                        windowManager.updateViewLayout(controlsView, controlsParams);
                        return true;
                    case MotionEvent.ACTION_UP:
                        SharedPreferences prefs = getSharedPreferences(MainActivity.PREFS, MODE_PRIVATE);
                        int percent = (int) (100f * stripParams.height / screenHeightPx);
                        prefs.edit().putInt(MainActivity.KEY_HEIGHT_PERCENT, percent).apply();
                        return true;
                }
                return false;
            }
        });
    }

    // ---------- Camera2 ----------

    private final TextureView.SurfaceTextureListener surfaceTextureListener = new TextureView.SurfaceTextureListener() {
        @Override
        public void onSurfaceTextureAvailable(SurfaceTexture surface, int width, int height) {
            openCamera(width, height);
        }

        @Override
        public void onSurfaceTextureSizeChanged(SurfaceTexture surface, int width, int height) {
            configureTransform(width, height);
        }

        @Override
        public boolean onSurfaceTextureDestroyed(SurfaceTexture surface) {
            return true;
        }

        @Override
        public void onSurfaceTextureUpdated(SurfaceTexture surface) {
        }
    };

    private void openCamera(int viewWidth, int viewHeight) {
        if (ContextCompat.checkSelfPermission(this, android.Manifest.permission.CAMERA)
                != PackageManager.PERMISSION_GRANTED) {
            Toast.makeText(this, "دسترسی دوربین وجود ندارد", Toast.LENGTH_LONG).show();
            stopSelf();
            return;
        }
        try {
            cameraId = selectCameraId();
            if (cameraId == null) {
                Toast.makeText(this, "دوربینی پیدا نشد", Toast.LENGTH_LONG).show();
                stopSelf();
                return;
            }

            CameraCharacteristics characteristics = cameraManager.getCameraCharacteristics(cameraId);
            Integer so = characteristics.get(CameraCharacteristics.SENSOR_ORIENTATION);
            sensorOrientation = so != null ? so : 90;

            StreamConfigurationMap map = characteristics.get(
                    CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            previewSize = chooseBestSize(map != null ? map.getOutputSizes(SurfaceTexture.class) : null);

            SurfaceTexture texture = textureView.getSurfaceTexture();
            if (texture != null && previewSize != null) {
                texture.setDefaultBufferSize(previewSize.getWidth(), previewSize.getHeight());
            }
            configureTransform(viewWidth, viewHeight);

            cameraManager.openCamera(cameraId, cameraStateCallback, bgHandler);
        } catch (CameraAccessException | SecurityException e) {
            Toast.makeText(this, "خطا در باز کردن دوربین", Toast.LENGTH_LONG).show();
            stopSelf();
        }
    }

    private String selectCameraId() {
        int pref = getCameraSourcePref();
        try {
            if (pref == 1) {
                String uw = CameraHelper.pickUltrawideCameraId(cameraManager);
                return uw != null ? uw : CameraHelper.pickMainCameraId(cameraManager);
            } else if (pref == 2) {
                return CameraHelper.pickMainCameraId(cameraManager);
            } else {
                String uw = CameraHelper.pickUltrawideCameraId(cameraManager);
                return uw != null ? uw : CameraHelper.pickMainCameraId(cameraManager);
            }
        } catch (Exception e) {
            return null;
        }
    }

    private Size chooseBestSize(Size[] choices) {
        if (choices == null || choices.length == 0) return new Size(1280, 720);
        // prefer a size close to 16:9 with reasonable resolution for performance
        Size best = choices[0];
        double targetRatio = 16.0 / 9.0;
        double bestDiff = Double.MAX_VALUE;
        for (Size s : choices) {
            if (s.getWidth() > 1920) continue; // cap resolution for perf
            double ratio = (double) Math.max(s.getWidth(), s.getHeight()) / Math.min(s.getWidth(), s.getHeight());
            double diff = Math.abs(ratio - targetRatio);
            if (diff < bestDiff) {
                bestDiff = diff;
                best = s;
            }
        }
        return best;
    }

    private final CameraDevice.StateCallback cameraStateCallback = new CameraDevice.StateCallback() {
        @Override
        public void onOpened(CameraDevice camera) {
            cameraDevice = camera;
            createCaptureSession();
        }

        @Override
        public void onDisconnected(CameraDevice camera) {
            camera.close();
            cameraDevice = null;
        }

        @Override
        public void onError(CameraDevice camera, int error) {
            camera.close();
            cameraDevice = null;
        }
    };

    private void createCaptureSession() {
        try {
            SurfaceTexture texture = textureView.getSurfaceTexture();
            if (texture == null) return;
            android.view.Surface surface = new android.view.Surface(texture);

            CaptureRequest.Builder builder =
                    cameraDevice.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
            builder.addTarget(surface);

            cameraDevice.createCaptureSession(Arrays.asList(surface),
                    new CameraCaptureSession.StateCallback() {
                        @Override
                        public void onConfigured(CameraCaptureSession session) {
                            captureSession = session;
                            try {
                                builder.set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO);
                                builder.set(CaptureRequest.CONTROL_AF_MODE,
                                        CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
                                session.setRepeatingRequest(builder.build(), null, bgHandler);
                            } catch (CameraAccessException e) {
                                e.printStackTrace();
                            }
                        }

                        @Override
                        public void onConfigureFailed(CameraCaptureSession session) {
                            Toast.makeText(OverlayService.this, "پیکربندی دوربین ناموفق بود", Toast.LENGTH_LONG).show();
                        }
                    }, bgHandler);
        } catch (CameraAccessException e) {
            e.printStackTrace();
        }
    }

    /**
     * Fits the camera buffer into the strip view (compensating sensor rotation,
     * assuming the phone is held in natural portrait orientation), then applies
     * an extra 2x vertical zoom pinned to the bottom edge so only the LOWER HALF
     * of the camera's field of view is shown, filling the whole strip. That lower
     * half is what points down toward the ground / the user's feet.
     */
    private void configureTransform(int viewWidth, int viewHeight) {
        if (textureView == null || previewSize == null) return;

        Matrix matrix = new Matrix();
        RectF viewRect = new RectF(0, 0, viewWidth, viewHeight);
        RectF bufferRect = new RectF(0, 0, previewSize.getHeight(), previewSize.getWidth());
        float centerX = viewRect.centerX();
        float centerY = viewRect.centerY();

        bufferRect.offset(centerX - bufferRect.centerX(), centerY - bufferRect.centerY());
        matrix.setRectToRect(viewRect, bufferRect, Matrix.ScaleToFit.FILL);

        float scale = Math.max(
                (float) viewHeight / previewSize.getHeight(),
                (float) viewWidth / previewSize.getWidth());
        matrix.postScale(scale, scale, centerX, centerY);
        matrix.postRotate(sensorOrientation, centerX, centerY);

        // crop to bottom half of the field of view, enlarged to fill the strip
        matrix.postScale(1f, 2f, 0, viewHeight);

        textureView.setTransform(matrix);
    }

    // ---------- Background thread ----------

    private void startBackgroundThread() {
        bgThread = new HandlerThread("LivePathCamera");
        bgThread.start();
        bgHandler = new Handler(bgThread.getLooper());
    }

    private void stopBackgroundThread() {
        if (bgThread != null) {
            bgThread.quitSafely();
            try {
                bgThread.join();
                bgThread = null;
                bgHandler = null;
            } catch (InterruptedException e) {
                e.printStackTrace();
            }
        }
    }

    private void closeCamera() {
        if (captureSession != null) {
            captureSession.close();
            captureSession = null;
        }
        if (cameraDevice != null) {
            cameraDevice.close();
            cameraDevice = null;
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        closeCamera();
        stopBackgroundThread();
        if (windowManager != null) {
            if (stripView != null) windowManager.removeView(stripView);
            if (controlsView != null) windowManager.removeView(controlsView);
        }
    }
}
