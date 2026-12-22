package com.auralabs.aura;


import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.util.Log;
import android.view.View;

import androidx.camera.view.TransformExperimental;
import androidx.camera.view.transform.OutputTransform;
import androidx.annotation.OptIn;

import com.google.mediapipe.tasks.components.containers.NormalizedLandmark;

import java.util.ArrayList;
import java.util.List;

/**
 * Hand overlay in the BeyondMotion style: plain blue bones, small white joints,
 * larger white fingertips, a thin circle spanning thumb tip to index tip
 * (it closes as you pinch) and corner brackets around the preview.
 */
@OptIn(markerClass = TransformExperimental.class)
public class HandSkeletonView extends View {

    private static final String TAG = "AURA_SKELETON";

    // Set to true if the skeleton is flipped left/right compared with your hand.
    private static final boolean MIRROR_X = true;

    // How much of each new frame is blended in (1 = no smoothing, lower = smoother).
    private static final float SMOOTHING = 0.6f;

    private static final int BLUE = Color.rgb(60, 185, 240);

    private static final int[][] CONNECTIONS = {
            {0, 1}, {1, 2}, {2, 3}, {3, 4},
            {0, 5}, {5, 6}, {6, 7}, {7, 8},
            {5, 9}, {9, 10}, {10, 11}, {11, 12},
            {9, 13}, {13, 14}, {14, 15}, {15, 16},
            {13, 17}, {17, 18}, {18, 19}, {19, 20},
            {0, 17}
    };

    private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint jointPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint gaugePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint gaugeFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint framePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint edgePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final List<float[][]> hands = new ArrayList<>();

    private boolean pinching;

    public HandSkeletonView(Context context) {
        super(context);
        setBackgroundColor(Color.TRANSPARENT);
        setWillNotDraw(false);

        linePaint.setColor(BLUE);
        linePaint.setStyle(Paint.Style.STROKE);
        linePaint.setStrokeWidth(dp(2.4f));
        linePaint.setStrokeCap(Paint.Cap.ROUND);
        linePaint.setStrokeJoin(Paint.Join.ROUND);

        jointPaint.setColor(Color.WHITE);
        jointPaint.setStyle(Paint.Style.FILL);

        gaugePaint.setColor(Color.argb(190, 60, 185, 240));
        gaugePaint.setStyle(Paint.Style.STROKE);
        gaugePaint.setStrokeWidth(dp(1.2f));

        gaugeFillPaint.setColor(Color.argb(60, 60, 185, 240));
        gaugeFillPaint.setStyle(Paint.Style.FILL);

        framePaint.setColor(BLUE);
        framePaint.setStyle(Paint.Style.STROKE);
        framePaint.setStrokeWidth(dp(3));
        framePaint.setStrokeCap(Paint.Cap.SQUARE);

        edgePaint.setColor(Color.argb(70, 60, 185, 240));
        edgePaint.setStyle(Paint.Style.STROKE);
        edgePaint.setStrokeWidth(dp(1));
    }

    /**
     * Maps MediaPipe landmarks (normalized in the upright image) directly
     * to view pixels, matching PreviewView's FILL_CENTER scaling and front-camera
     * mirroring. previewTransform is kept only so MainActivity needs no changes.
     */
    @OptIn(markerClass = TransformExperimental.class)
    public void setLandmarks(
            List<List<NormalizedLandmark>> results,
            HandDetectionHelper.FrameInfo frameInfo,
            OutputTransform previewTransform) {

        if (results == null || frameInfo == null ||
                frameInfo.imageWidth <= 0 || frameInfo.imageHeight <= 0 ||
                getWidth() <= 0 || getHeight() <= 0) {
            return;
        }

        List<float[][]> mappedHands = new ArrayList<>();

        try {
            final float uprightW = frameInfo.imageWidth;
            final float uprightH = frameInfo.imageHeight;
            final float viewW = getWidth();
            final float viewH = getHeight();
            // PreviewView.ScaleType.FILL_CENTER: uniform scale, centered, cropped.
            final float scale = Math.max(viewW / uprightW, viewH / uprightH);
            final float offsetX = (viewW - uprightW * scale) / 2f;
            final float offsetY = (viewH - uprightH * scale) / 2f;

            for (List<NormalizedLandmark> hand : results) {
                if (hand == null || hand.size() < 21) continue;

                float[][] points = new float[21][2];
                boolean valid = true;
                for (int i = 0; i < 21; i++) {
                    float px = hand.get(i).x() * uprightW * scale + offsetX;
                    float py = hand.get(i).y() * uprightH * scale + offsetY;
                    if (MIRROR_X) px = viewW - px;
                    if (Float.isNaN(px) || Float.isInfinite(px) ||
                            Float.isNaN(py) || Float.isInfinite(py)) {
                        valid = false;
                        break;
                    }
                    // Do not clamp individual landmarks. Clamping distorts the
                    // hand shape when a point is near or outside the preview edge.
                    points[i][0] = px;
                    points[i][1] = py;
                }
                if (valid) mappedHands.add(points);
            }

            // Blend with the previous frame to remove jitter (same hand count only).
            if (mappedHands.size() == hands.size()) {
                for (int h = 0; h < mappedHands.size(); h++) {
                    float[][] cur = mappedHands.get(h);
                    float[][] prev = hands.get(h);
                    for (int i = 0; i < 21; i++) {
                        cur[i][0] = prev[i][0] + (cur[i][0] - prev[i][0]) * SMOOTHING;
                        cur[i][1] = prev[i][1] + (cur[i][1] - prev[i][1]) * SMOOTHING;
                    }
                }
            }

            hands.clear();
            hands.addAll(mappedHands);
            postInvalidateOnAnimation();

        } catch (Exception error) {
            // Keep the last valid skeleton visible if a transient frame transform
            // is unavailable instead of unexpectedly making the skeleton disappear.
            Log.e(TAG, "Landmark-to-preview mapping failed", error);
        }
    }

    /** Called every frame with the recogniser result; only the pinch state is shown. */
    public void setGesture(GestureRecognizer.Result result) {
        pinching = result != null && result.present && result.pinching;
    }

    public void clear() {
        hands.clear();
        pinching = false;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (getWidth() <= 0 || getHeight() <= 0) return;

        drawFrame(canvas);

        for (float[][] hand : hands) {

            // Circle from thumb tip to index tip: it closes as you pinch.
            float cx = (hand[4][0] + hand[8][0]) / 2f;
            float cy = (hand[4][1] + hand[8][1]) / 2f;
            float radius = (float) Math.hypot(
                    hand[4][0] - hand[8][0], hand[4][1] - hand[8][1]) / 2f;
            if (pinching) canvas.drawCircle(cx, cy, Math.max(radius, dp(6)), gaugeFillPaint);
            canvas.drawCircle(cx, cy, radius, gaugePaint);

            for (int[] link : CONNECTIONS) {
                canvas.drawLine(
                        hand[link[0]][0], hand[link[0]][1],
                        hand[link[1]][0], hand[link[1]][1], linePaint);
            }

            for (int i = 0; i < 21; i++) {
                boolean fingertip = i == 4 || i == 8 ||
                        i == 12 || i == 16 || i == 20;
                canvas.drawCircle(
                        hand[i][0], hand[i][1],
                        fingertip ? dp(3.6f) : dp(2.2f), jointPaint);
            }
        }
    }

    private void drawFrame(Canvas canvas) {
        float margin = dp(9);
        float length = dp(22);
        float left = margin;
        float top = margin;
        float right = getWidth() - margin;
        float bottom = getHeight() - margin;

        // Faint border joining the brackets.
        canvas.drawRect(left, top, right, bottom, edgePaint);

        canvas.drawLine(left, top, left + length, top, framePaint);
        canvas.drawLine(left, top, left, top + length, framePaint);
        canvas.drawLine(right - length, top, right, top, framePaint);
        canvas.drawLine(right, top, right, top + length, framePaint);
        canvas.drawLine(left, bottom - length, left, bottom, framePaint);
        canvas.drawLine(left, bottom, left + length, bottom, framePaint);
        canvas.drawLine(right, bottom - length, right, bottom, framePaint);
        canvas.drawLine(right - length, bottom, right, bottom, framePaint);
    }

    private float dp(float value) {
        return value * getResources().getDisplayMetrics().density;
    }
}
