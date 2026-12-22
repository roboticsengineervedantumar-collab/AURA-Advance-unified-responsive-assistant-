
package com.auralabs.aura;

import android.Manifest;
import android.app.Activity;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.camera.core.CameraSelector;
import androidx.camera.core.ImageAnalysis;
import androidx.camera.core.Preview;
import androidx.camera.core.UseCaseGroup;
import androidx.camera.core.ViewPort;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.camera.view.PreviewView;
import androidx.camera.view.TransformExperimental;
import androidx.camera.view.transform.OutputTransform;
import androidx.annotation.OptIn;
import androidx.core.content.ContextCompat;
import androidx.lifecycle.Lifecycle;
import androidx.lifecycle.LifecycleOwner;
import androidx.lifecycle.LifecycleRegistry;

import com.google.common.util.concurrent.ListenableFuture;
import com.google.mediapipe.tasks.components.containers.NormalizedLandmark;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.List;
import java.util.Locale;

@OptIn(markerClass = TransformExperimental.class)
public class MainActivity extends Activity implements LifecycleOwner {

    private static final int CAMERA_PERMISSION_REQUEST = 701;

    private final LifecycleRegistry lifecycleRegistry =
            new LifecycleRegistry(this);

    private FrameLayout root;
    private WebView webView;

    private LinearLayout cameraPanel;
    private LinearLayout cameraControls;

    private PreviewView previewView;
    private HandSkeletonView skeletonView;
    private TextView cameraStatus;
    private TextView cameraTitle;

    private final GestureRecognizer gestureRecognizer = new GestureRecognizer();
    private boolean lastGesturePresent = false;
    private TextView visionOrb;

    private ProcessCameraProvider cameraProvider;
    private ImageAnalysis imageAnalysis;
    private HandDetectionHelper handDetectionHelper;
    private ExecutorService cameraExecutor;
    private boolean detectorInitializing = false;
    private int cameraSessionId = 0;

    private boolean cameraStartRequested = false;
    private boolean orbDragging = false;

    private float orbDownX;
    private float orbDownY;
    private float orbStartX;
    private float orbStartY;

    private int touchSlop;

    @Override
    public Lifecycle getLifecycle() {
        return lifecycleRegistry;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        lifecycleRegistry.handleLifecycleEvent(
                Lifecycle.Event.ON_CREATE);

        touchSlop = ViewConfiguration.get(this)
                .getScaledTouchSlop();

        // Dedicated background thread for MediaPipe and camera analysis.
        cameraExecutor = Executors.newSingleThreadExecutor();

        getWindow().setStatusBarColor(Color.rgb(2, 8, 13));
        getWindow().setNavigationBarColor(Color.rgb(2, 8, 13));

        root = new FrameLayout(this);
        root.setBackgroundColor(Color.rgb(2, 8, 13));

        webView = new WebView(this);
        webView.setBackgroundColor(Color.rgb(2, 8, 13));

        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(true);

        webView.setWebChromeClient(new WebChromeClient());

        webView.addJavascriptInterface(
                new CameraBridge(), "AURA_CAMERA");

        root.addView(webView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        createCameraPanel();
        createVisionOrb();

        setContentView(root);

        webView.loadUrl(
                "file:///android_asset/index.html");
    }

    // ---------------- CAMERA PANEL ----------------

    private void createCameraPanel() {

        cameraPanel = new LinearLayout(this);
        cameraPanel.setOrientation(LinearLayout.VERTICAL);
        cameraPanel.setPadding(
                dp(10), dp(9), dp(10), dp(10));

        cameraPanel.setBackground(panelBackground());
        cameraPanel.setElevation(dp(12));
        cameraPanel.setVisibility(View.GONE);

        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setOrientation(LinearLayout.HORIZONTAL);

        cameraTitle = new TextView(this);
        cameraTitle.setText("A.U.R.A. / VISION");
        cameraTitle.setTextColor(Color.rgb(126, 250, 244));
        cameraTitle.setTextSize(12);
        cameraTitle.setTypeface(
                Typeface.DEFAULT, Typeface.BOLD);

        header.addView(cameraTitle,
                new LinearLayout.LayoutParams(
                        0, dp(34), 1));

        Button closeButton = smallButton("×");

        closeButton.setOnClickListener(
                v -> closeCameraPanel());

        header.addView(closeButton,
                new LinearLayout.LayoutParams(
                        dp(38), dp(34)));

        cameraPanel.addView(header);

        // Drag the panel using its title.
        cameraTitle.setOnTouchListener(
                createDragListener(cameraPanel));

        cameraStatus = new TextView(this);
        cameraStatus.setText("CAMERA INITIALIZING");
        cameraStatus.setTextColor(Color.rgb(112, 190, 199));
        cameraStatus.setTextSize(10);
        cameraStatus.setPadding(
                dp(2), dp(2), dp(2), dp(7));

        cameraPanel.addView(cameraStatus);

        // Preview and skeleton share one container so their coordinates align.
        FrameLayout previewContainer = new FrameLayout(this);

        previewView = new PreviewView(this);
        previewView.setImplementationMode(
                PreviewView.ImplementationMode.COMPATIBLE);

        // FIT_CENTER avoids cropping the camera frame under the landmarks.
        previewView.setScaleType(
                PreviewView.ScaleType.FILL_CENTER);

        previewView.setBackgroundColor(Color.rgb(1, 9, 14));

        previewContainer.addView(previewView,
                new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT));

        skeletonView = new HandSkeletonView(this);

        previewContainer.addView(skeletonView,
                new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT));

        cameraPanel.addView(previewContainer,
                new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        dp(318)));

        cameraControls = new LinearLayout(this);
        cameraControls.setOrientation(
                LinearLayout.HORIZONTAL);

        cameraControls.setGravity(
                Gravity.CENTER_VERTICAL);

        cameraControls.setPadding(0, dp(8), 0, 0);

        Button minimizeButton = smallButton("MINIMIZE");

        minimizeButton.setOnClickListener(
                v -> minimizeCameraPanel());

        cameraControls.addView(minimizeButton,
                new LinearLayout.LayoutParams(
                        0, dp(36), 1));

        Button tutorialButton = smallButton("TUTORIAL");

        tutorialButton.setOnClickListener(
                v -> showGestureHelp());

        LinearLayout.LayoutParams tutorialParams =
                new LinearLayout.LayoutParams(
                        0, dp(36), 1);

        tutorialParams.leftMargin = dp(7);

        cameraControls.addView(tutorialButton, tutorialParams);

        cameraPanel.addView(cameraControls);

        FrameLayout.LayoutParams panelParams =
                new FrameLayout.LayoutParams(
                        dp(258),
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        Gravity.BOTTOM | Gravity.END);

        panelParams.setMargins(
                dp(10), dp(10), dp(12), dp(82));

        root.addView(cameraPanel, panelParams);
    }

    // ---------------- MINIMIZED VISION ORB ----------------

    private void createVisionOrb() {

        visionOrb = new TextView(this);

        visionOrb.setText("◉");
        visionOrb.setTextSize(23);
        visionOrb.setTextColor(
                Color.rgb(180, 255, 255));

        visionOrb.setGravity(Gravity.CENTER);

        GradientDrawable orbBackground =
                new GradientDrawable();

        orbBackground.setColor(
                Color.rgb(5, 48, 65));

        orbBackground.setCornerRadius(dp(14));

        orbBackground.setStroke(
                dp(1), Color.rgb(56, 238, 245));

        visionOrb.setBackground(orbBackground);
        visionOrb.setElevation(dp(20));

        visionOrb.setVisibility(View.GONE);

        FrameLayout.LayoutParams orbParams =
                new FrameLayout.LayoutParams(
                        dp(48), dp(48),
                        Gravity.BOTTOM | Gravity.END);

        orbParams.setMargins(
                dp(12), dp(12), dp(18), dp(100));

        root.addView(visionOrb, orbParams);

        visionOrb.setOnTouchListener(
                (view, event) -> handleOrbTouch(event));
    }

    private boolean handleOrbTouch(MotionEvent event) {

        switch (event.getAction()) {

            case MotionEvent.ACTION_DOWN:

                orbDragging = false;

                orbDownX = event.getRawX();
                orbDownY = event.getRawY();

                int[] orbLocation = new int[2];
                int[] rootLocation = new int[2];

                visionOrb.getLocationOnScreen(orbLocation);
                root.getLocationOnScreen(rootLocation);

                orbStartX = orbLocation[0] - rootLocation[0];
                orbStartY = orbLocation[1] - rootLocation[1];

                return true;

            case MotionEvent.ACTION_MOVE:

                float moveX = event.getRawX() - orbDownX;
                float moveY = event.getRawY() - orbDownY;

                if (Math.abs(moveX) > touchSlop ||
                        Math.abs(moveY) > touchSlop) {

                    orbDragging = true;
                }

                if (orbDragging) {
                    moveFloatingView(
                            visionOrb,
                            orbStartX + moveX,
                            orbStartY + moveY);
                }

                return true;

            case MotionEvent.ACTION_UP:

                if (!orbDragging) {
                    restoreCameraPanel();
                }

                return true;

            case MotionEvent.ACTION_CANCEL:
                return true;
        }

        return true;
    }

    // ---------------- DRAGGING ----------------

    private View.OnTouchListener createDragListener(
            View target) {

        return new View.OnTouchListener() {

            float downX, downY;
            float startX, startY;
            boolean dragging;

            @Override
            public boolean onTouch(View view,
                                   MotionEvent event) {

                switch (event.getAction()) {

                    case MotionEvent.ACTION_DOWN:

                        downX = event.getRawX();
                        downY = event.getRawY();

                        int[] targetLocation = new int[2];
                        int[] rootLocation = new int[2];

                        target.getLocationOnScreen(
                                targetLocation);

                        root.getLocationOnScreen(rootLocation);

                        startX = targetLocation[0]
                                - rootLocation[0];

                        startY = targetLocation[1]
                                - rootLocation[1];

                        dragging = false;

                        return true;

                    case MotionEvent.ACTION_MOVE:

                        float dx = event.getRawX() - downX;
                        float dy = event.getRawY() - downY;

                        if (Math.abs(dx) > touchSlop ||
                                Math.abs(dy) > touchSlop) {

                            dragging = true;
                        }

                        if (dragging) {
                            moveFloatingView(
                                    target,
                                    startX + dx,
                                    startY + dy);
                        }

                        return true;

                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        return true;
                }

                return true;
            }
        };
    }

    private void moveFloatingView(
            View view, float x, float y) {

        if (root.getWidth() == 0 ||
                root.getHeight() == 0) return;

        int maxX = Math.max(
                0, root.getWidth() - view.getWidth());

        int maxY = Math.max(
                0, root.getHeight() - view.getHeight());

        int finalX = Math.max(
                0, Math.min((int) x, maxX));

        int finalY = Math.max(
                0, Math.min((int) y, maxY));

        FrameLayout.LayoutParams params =
                (FrameLayout.LayoutParams)
                        view.getLayoutParams();

        params.gravity = Gravity.TOP | Gravity.START;

        params.leftMargin = finalX;
        params.topMargin = finalY;

        params.rightMargin = 0;
        params.bottomMargin = 0;

        view.setLayoutParams(params);
    }

    // ---------------- PANEL CONTROLS ----------------

    private void showCameraPanel() {

        cameraPanel.setVisibility(View.VISIBLE);
        visionOrb.setVisibility(View.GONE);

        previewView.setVisibility(View.VISIBLE);
        cameraControls.setVisibility(View.VISIBLE);
    }

    private void minimizeCameraPanel() {

        // Keep CameraX running.
        cameraPanel.setVisibility(View.GONE);

        // Show the compact 48 dp orb.
        visionOrb.setVisibility(View.VISIBLE);
    }

    private void restoreCameraPanel() {

        visionOrb.setVisibility(View.GONE);

        cameraPanel.setVisibility(View.VISIBLE);

        previewView.setVisibility(View.VISIBLE);
        cameraControls.setVisibility(View.VISIBLE);
    }

    private void closeCameraPanel() {

        stopCamera();

        cameraPanel.setVisibility(View.GONE);
        visionOrb.setVisibility(View.GONE);
    }

    // ---------------- CAMERA INITIALIZATION ----------------

    private void startCamera() {

        showCameraPanel();

        cameraSessionId++;
        cameraStartRequested = true;

        if (ContextCompat.checkSelfPermission(
                this, Manifest.permission.CAMERA)
                != PackageManager.PERMISSION_GRANTED) {

            cameraStatus.setText(
                    "CAMERA PERMISSION REQUIRED");

            requestPermissions(
                    new String[]{Manifest.permission.CAMERA},
                    CAMERA_PERMISSION_REQUEST);

            return;
        }

        cameraStatus.setText(
                "CONNECTING TO FRONT CAMERA...");

        getCameraProvider();
    }

    private void getCameraProvider() {

        if (cameraProvider != null) {
            bindFrontCamera();
            return;
        }

        try {

            ListenableFuture<ProcessCameraProvider> future =
                    ProcessCameraProvider.getInstance(this);

            future.addListener(() -> {

                try {

                    cameraProvider = future.get();

                    if (cameraStartRequested) {
                        bindFrontCamera();
                    }

                } catch (Exception error) {

                    showCameraError(
                            "CAMERA INITIALIZATION FAILED");

                    android.util.Log.e(
                            "AURA_CAMERA",
                            "Camera provider failed",
                            error);
                }

            }, getMainExecutor());

        } catch (Exception error) {

            showCameraError(
                    "CAMERA INITIALIZATION FAILED");

            android.util.Log.e(
                    "AURA_CAMERA",
                    "Camera provider error",
                    error);
        }
    }

    private void bindFrontCamera() {

        if (!cameraStartRequested || previewView == null ||
                cameraProvider == null || detectorInitializing) {
            return;
        }

        try {
            Preview preview = new Preview.Builder().build();
            preview.setSurfaceProvider(previewView.getSurfaceProvider());

            imageAnalysis = new ImageAnalysis.Builder()
                    .setBackpressureStrategy(
                            ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build();

            cameraProvider.unbindAll();
            detectorInitializing = true;
            final int sessionId = cameraSessionId;
            cameraStatus.setText("LOADING HAND DETECTION MODEL...");

            // Load MediaPipe away from the UI thread.
            cameraExecutor.execute(() -> {
                HandDetectionHelper newHelper = null;

                try {
                    newHelper = new HandDetectionHelper(
                            getApplicationContext(),
                            new HandDetectionHelper.Listener() {
                                @Override
                                public void onResults(
                                        List<List<com.google.mediapipe.tasks.components.containers.NormalizedLandmark>> landmarks,
                                        HandDetectionHelper.FrameInfo frameInfo) {

                                    // Run gesture mathematics on the MediaPipe callback thread.
                                    // Keep only Android View and WebView updates on the UI thread.
                                    GestureRecognizer.Result gestureResult =
                                            recognizeGestures(landmarks, frameInfo);

                                    runOnUiThread(() -> {
                                        if (!cameraStartRequested) return;

                                        if (skeletonView != null) {
                                            skeletonView.setGesture(gestureResult);
                                        }
                                        sendGestureToWeb(gestureResult);

                                        if (skeletonView != null && previewView != null) {
                                            OutputTransform previewTransform =
                                                    previewView.getOutputTransform();
                                            if (previewTransform != null) {
                                                skeletonView.setLandmarks(
                                                        landmarks,
                                                        frameInfo,
                                                        previewTransform);
                                            }
                                        }

                                        if (cameraStatus != null) {
    int handCount = landmarks.size();
    int landmarkCount = handCount * 21;

    String rotation = frameInfo.rotationDegrees + "°";

    if (handCount == 0) {
        cameraStatus.setText(
                "TRACKING · NO HAND · ROTATION: " + rotation);
    } else {
        cameraStatus.setText(
                "HANDS: " + handCount +
                " · LANDMARKS: " + landmarkCount +
                " · ROTATION: " + rotation);
    }
}
                                    });
                                }

                                @Override
                                public void onError(String message) {
                                    runOnUiThread(() -> {
                                        if (cameraStartRequested &&
                                                cameraStatus != null) {
                                            cameraStatus.setText(
                                                    "HAND TRACKING ERROR");
                                        }
                                    });
                                    android.util.Log.e(
                                            "AURA_HAND", message);
                                }
                            });

                    HandDetectionHelper readyHelper = newHelper;
                    runOnUiThread(() -> {
                        if (sessionId == cameraSessionId) {
                            detectorInitializing = false;
                        }

                        // The user may have stopped the camera while the
                        // model was loading. Do not bind in that case.
                        if (!cameraStartRequested ||
                                sessionId != cameraSessionId ||
                                isFinishing() || isDestroyed() ||
                                cameraProvider == null || imageAnalysis == null) {
                            readyHelper.close();
                            return;
                        }

                        handDetectionHelper = readyHelper;
                        imageAnalysis.setAnalyzer(
                                cameraExecutor, handDetectionHelper);

                        try {
                            // Preview and ImageAnalysis must share one ViewPort.
                            // This is what makes CameraX coordinate mapping reliable.
                            ViewPort viewPort = previewView.getViewPort();
                            if (viewPort == null) {
                                readyHelper.close();
                                handDetectionHelper = null;
                                showCameraError("PREVIEW NOT READY · TRY AGAIN");
                                return;
                            }

                            UseCaseGroup useCaseGroup = new UseCaseGroup.Builder()
                                    .setViewPort(viewPort)
                                    .addUseCase(preview)
                                    .addUseCase(imageAnalysis)
                                    .build();

                            cameraProvider.bindToLifecycle(
                                    MainActivity.this,
                                    CameraSelector.DEFAULT_FRONT_CAMERA,
                                    useCaseGroup);

                            cameraStatus.setText(
                                    "● FRONT CAMERA ACTIVE · FINDING HANDS");

                        } catch (Exception bindError) {
                            showCameraError(
                                    "FRONT CAMERA UNAVAILABLE");
                            android.util.Log.e(
                                    "AURA_CAMERA",
                                    "Camera binding failed",
                                    bindError);
                            stopCamera();
                        }
                    });

                } catch (Exception error) {
                    if (newHelper != null) {
                        newHelper.close();
                    }

                    runOnUiThread(() -> {
                        if (sessionId == cameraSessionId) {
                            detectorInitializing = false;
                            if (cameraStartRequested) {
                                showCameraError(
                                        "HAND MODEL INITIALIZATION FAILED");
                            }
                        }
                    });

                    android.util.Log.e(
                            "AURA_HAND",
                            "Hand detector initialization failed",
                            error);
                }
            });

        } catch (Exception error) {
            detectorInitializing = false;
            showCameraError("CAMERA INITIALIZATION FAILED");
            android.util.Log.e(
                    "AURA_CAMERA",
                    "Camera binding setup failed",
                    error);
        }
    }

    private void showCameraError(String message) {

        runOnUiThread(() -> {

            if (cameraStatus != null) {
                cameraStatus.setText(message);
            }
        });
    }

    private void stopCamera() {

        cameraStartRequested = false;
        cameraSessionId++;
        detectorInitializing = false;

        if (imageAnalysis != null) {
            imageAnalysis.clearAnalyzer();
            imageAnalysis = null;
        }

        if (cameraProvider != null) {
            cameraProvider.unbindAll();
        }

        if (handDetectionHelper != null) {
            try {
                handDetectionHelper.close();
            } catch (Exception error) {
                android.util.Log.e(
                        "AURA_HAND", "Error closing hand detector", error);
            }
            handDetectionHelper = null;
        }

        if (skeletonView != null) {
            skeletonView.clear();
        }

        gestureRecognizer.reset();
        lastGesturePresent = false;

        if (webView != null) {
            webView.evaluateJavascript(
                    "window.AuraGesture&&window.AuraGesture.stop()", null);
        }

        if (cameraStatus != null) {
            cameraStatus.setText("CAMERA STOPPED");
        }
    }

    // ---------------- GESTURES ----------------

    private GestureRecognizer.Result recognizeGestures(
            List<List<NormalizedLandmark>> landmarks,
            HandDetectionHelper.FrameInfo info) {

        float[][] points = null;

        if (landmarks != null && !landmarks.isEmpty()
                && landmarks.get(0).size() >= 21) {

            List<NormalizedLandmark> hand = landmarks.get(0);
            points = new float[21][2];

            for (int i = 0; i < 21; i++) {
                points[i][0] = hand.get(i).x();
                points[i][1] = hand.get(i).y();
            }
        }

        return gestureRecognizer.process(
                points, info.imageWidth, info.imageHeight,
                SystemClock.uptimeMillis());
    }

    private void sendGestureToWeb(GestureRecognizer.Result r) {

        // Nothing to say while there is still no hand.
        if (!r.present && !lastGesturePresent) return;

        lastGesturePresent = r.present;

        if (webView == null) return;

        String js = String.format(Locale.US,
                "window.AuraGesture&&window.AuraGesture.update(%b,%.4f,%.4f,%b,%d,%.4f,%b)",
                r.present, r.cursorX, r.cursorY, r.pinching,
                r.event, r.scrollDy, r.scrolling);

        webView.evaluateJavascript(js, null);
    }

    private void showGestureHelp() {

        // Tuck the camera panel away so the tutorial is fully visible.
        minimizeCameraPanel();

        webView.evaluateJavascript(
                "window.AuraGesture&&window.AuraGesture.showTutorial(false)", null);
    }

    // ---------------- DESIGN HELPERS ----------------

    private GradientDrawable panelBackground() {

        GradientDrawable bg = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{
                        Color.rgb(5, 31, 42),
                        Color.rgb(2, 13, 21)
                });

        bg.setCornerRadius(dp(13));

        bg.setStroke(
                dp(1), Color.rgb(27, 133, 145));

        return bg;
    }

    private Button smallButton(String label) {

        Button button = new Button(this);

        button.setText(label);
        button.setTextSize(9);

        button.setTextColor(
                Color.rgb(213, 255, 255));

        button.setAllCaps(false);

        button.setPadding(dp(5), 0, dp(5), 0);

        GradientDrawable bg = new GradientDrawable();

        bg.setColor(Color.rgb(7, 48, 59));
        bg.setCornerRadius(dp(7));

        bg.setStroke(
                dp(1), Color.rgb(32, 190, 199));

        button.setBackground(bg);

        return button;
    }

    private int dp(float value) {

        return (int) (
                value *
                getResources().getDisplayMetrics().density
                + 0.5f);
    }

    // ---------------- JAVASCRIPT BRIDGE ----------------

    private class CameraBridge {

        @JavascriptInterface
        public void startCamera() {

            runOnUiThread(() ->
                    MainActivity.this.startCamera());
        }

        @JavascriptInterface
        public void stopCamera() {

            runOnUiThread(() ->
                    MainActivity.this.stopCamera());
        }

        @JavascriptInterface
        public void closePanel() {

            runOnUiThread(() ->
                    MainActivity.this.closeCameraPanel());
        }
    }

    // ---------------- PERMISSIONS ----------------

    @Override
    public void onRequestPermissionsResult(
            int requestCode,
            String[] permissions,
            int[] grantResults) {

        super.onRequestPermissionsResult(
                requestCode, permissions, grantResults);

        if (requestCode == CAMERA_PERMISSION_REQUEST) {

            if (grantResults.length > 0 &&
                    grantResults[0] ==
                    PackageManager.PERMISSION_GRANTED) {

                cameraStatus.setText(
                        "PERMISSION GRANTED · STARTING CAMERA");

                getCameraProvider();

            } else {

                cameraStartRequested = false;

                cameraStatus.setText(
                        "CAMERA PERMISSION DENIED");
            }
        }
    }

    // ---------------- ACTIVITY LIFECYCLE ----------------

    // ---------------- ACTIVITY LIFECYCLE ----------------

    @Override
    protected void onStart() {
        super.onStart();
        lifecycleRegistry.handleLifecycleEvent(
                Lifecycle.Event.ON_START);
    }

    @Override
    protected void onResume() {
        super.onResume();
        lifecycleRegistry.handleLifecycleEvent(
                Lifecycle.Event.ON_RESUME);
    }

    @Override
    protected void onPause() {
        lifecycleRegistry.handleLifecycleEvent(
                Lifecycle.Event.ON_PAUSE);
        super.onPause();
    }

    @Override
    protected void onStop() {
        lifecycleRegistry.handleLifecycleEvent(
                Lifecycle.Event.ON_STOP);
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        stopCamera();

        lifecycleRegistry.handleLifecycleEvent(
                Lifecycle.Event.ON_DESTROY);

        if (webView != null) {
            webView.destroy();
        }

        if (cameraExecutor != null) {
            cameraExecutor.shutdown();
        }

        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (cameraPanel != null &&
                cameraPanel.getVisibility() == View.VISIBLE) {
            closeCameraPanel();

        } else if (visionOrb != null &&
                visionOrb.getVisibility() == View.VISIBLE) {
            closeCameraPanel();

        } else if (webView != null &&
                webView.canGoBack()) {
            webView.goBack();

        } else {
            super.onBackPressed();
        }
    }
}
