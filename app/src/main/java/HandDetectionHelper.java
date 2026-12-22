package com.auralabs.aura;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Matrix;
import android.os.SystemClock;
import android.util.Log;

import androidx.camera.core.ImageAnalysis;
import androidx.camera.core.ImageProxy;

import com.google.mediapipe.framework.image.BitmapImageBuilder;
import com.google.mediapipe.framework.image.MPImage;
import com.google.mediapipe.tasks.components.containers.NormalizedLandmark;
import com.google.mediapipe.tasks.core.BaseOptions;
import com.google.mediapipe.tasks.vision.core.RunningMode;
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarker;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public class HandDetectionHelper implements ImageAnalysis.Analyzer {

    private static final String TAG = "AURA_HAND";

    public static final class FrameInfo {
        /** Size of the UPRIGHT image that MediaPipe analysed. */
        public final int imageWidth;
        public final int imageHeight;
        /** Rotation CameraX reported (already applied to the bitmap; for display only). */
        public final int rotationDegrees;

        FrameInfo(int width, int height, int rotation) {
            imageWidth = width;
            imageHeight = height;
            rotationDegrees = rotation;
        }
    }

    public interface Listener {
        void onResults(List<List<NormalizedLandmark>> landmarks, FrameInfo frameInfo);
        void onError(String message);
    }

    private final HandLandmarker handLandmarker;
    private final Listener listener;
    private final Map<Long, FrameInfo> pendingFrames = new ConcurrentHashMap<>();

    private long lastTimestamp = 0;

    public HandDetectionHelper(Context context, Listener listener) throws Exception {
        this.listener = listener;

        BaseOptions baseOptions = BaseOptions.builder()
                .setModelAssetPath("hand_landmarker.task")
                .build();

        HandLandmarker.HandLandmarkerOptions options =
                HandLandmarker.HandLandmarkerOptions.builder()
                        .setBaseOptions(baseOptions)
                        .setRunningMode(RunningMode.LIVE_STREAM)
                        .setNumHands(1)
                        .setMinHandDetectionConfidence(0.5f)
                        .setMinHandPresenceConfidence(0.5f)
                        .setMinTrackingConfidence(0.5f)
                        .setResultListener((result, inputImage) -> {
                            FrameInfo frameInfo = pendingFrames.remove(result.timestampMs());
                            if (this.listener != null && frameInfo != null) {
                                this.listener.onResults(result.landmarks(), frameInfo);
                            }
                        })
                        .setErrorListener(error -> {
                            Log.e(TAG, "Detection error", error);
                            if (this.listener != null) {
                                this.listener.onError(error.getMessage());
                            }
                        })
                        .build();

        handLandmarker = HandLandmarker.createFromOptions(context, options);
    }

    @Override
    public void analyze(ImageProxy imageProxy) {
        long timestamp = 0;
        try {
            int rotation = imageProxy.getImageInfo().getRotationDegrees();

            // Rotate the frame upright OURSELVES, so MediaPipe's landmarks are
            // normalized in exactly the upright image the preview shows.
            Bitmap raw = imageProxy.toBitmap();
            Bitmap upright = raw;
            if (rotation != 0) {
                Matrix matrix = new Matrix();
                matrix.postRotate(rotation);
                upright = Bitmap.createBitmap(
                        raw, 0, 0, raw.getWidth(), raw.getHeight(), matrix, true);
            }
            int width = upright.getWidth();
            int height = upright.getHeight();

            MPImage mpImage = new BitmapImageBuilder(upright).build();

            timestamp = SystemClock.uptimeMillis();
            if (timestamp <= lastTimestamp) timestamp = lastTimestamp + 1;
            lastTimestamp = timestamp;

            pendingFrames.put(timestamp,
                    new FrameInfo(width, height, rotation));

            if (pendingFrames.size() > 12) {
                long oldest = Long.MAX_VALUE;
                for (Long key : pendingFrames.keySet()) {
                    if (key < oldest) oldest = key;
                }
                if (oldest != Long.MAX_VALUE) pendingFrames.remove(oldest);
            }

            handLandmarker.detectAsync(mpImage, timestamp);

        } catch (Exception error) {
            if (timestamp != 0) pendingFrames.remove(timestamp);
            Log.e(TAG, "Frame processing failed", error);
            if (listener != null) listener.onError(error.getMessage());
        } finally {
            imageProxy.close();
        }
    }

    public void close() {
        pendingFrames.clear();
        handLandmarker.close();
    }
}
