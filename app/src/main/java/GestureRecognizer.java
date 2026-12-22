package com.auralabs.aura;

/**
 * Turns the 21 MediaPipe hand landmarks of one hand into UI gestures.
 * Pure Java (no Android classes) so the logic is easy to test and tune.
 *
 * - POINT : index fingertip moves the cursor (smoothed with a One-Euro filter).
 * - PINCH : thumb + index touching. The cursor keeps following the index
 *           fingertip. Releasing before the hold delay clicks; holding longer
 *           activates scroll mode, driven by the same cursor's vertical motion.
 * - SWIPE : open palm moving quickly left or right.
 *
 * Landmark input is the raw MediaPipe output for the upright camera image
 * (x, y in 0..1). Mirroring for the front camera is handled in here.
 */
public class GestureRecognizer {

    public static final int EVENT_NONE = 0;
    public static final int EVENT_CLICK = 1;
    /** Hand moved to the user's left. */
    public static final int EVENT_SWIPE_LEFT = 2;
    /** Hand moved to the user's right. */
    public static final int EVENT_SWIPE_RIGHT = 3;

    public static final class Result {
        public boolean present;
        /** Cursor position as a fraction of the screen (0..1). */
        public float cursorX;
        public float cursorY;
        public boolean pinching;
        /** True only on the frame the pinch begins. */
        public boolean pinchStarted;
        /** One-shot event for this frame. */
        public int event = EVENT_NONE;
        /** Vertical scroll amount this frame, as a screen fraction (+ = hand moved down). */
        public float scrollDy;
        public boolean scrolling;
        public String label = "";
    }

    // ---- tuning -------------------------------------------------------

    /** Thumb-index distance / hand size below which a pinch starts / ends. */
    private static final float PINCH_ON = 0.43f;
    private static final float PINCH_OFF = 0.67f;

    /** Part of the camera frame that maps to the whole screen (so edges are reachable). */
    private static final float REACH_X0 = 0.12f, REACH_X1 = 0.88f;
    private static final float REACH_Y0 = 0.10f, REACH_Y1 = 0.70f;

    /** Holding a pinch this long changes it from a click into scroll mode. */
    private static final long SCROLL_HOLD_MS = 750;

    private static final long SWIPE_WINDOW_MS = 350;
    private static final long SWIPE_MIN_MS = 100;
    private static final float SWIPE_MIN_DX = 0.22f;
    private static final long SWIPE_COOLDOWN_MS = 900;
    private static final long CLICK_SUPPRESS_AFTER_SWIPE_MS = 500;

    // ---- state --------------------------------------------------------

    private final OneEuro fu = new OneEuro();
    private final OneEuro fv = new OneEuro();
    private static final int PALM_N = 24;
    private final long[] pT = new long[PALM_N];
    private final float[] pX = new float[PALM_N];
    private final float[] pY = new float[PALM_N];
    private int pCount, pHead;

    private boolean pinching;
    private long pinchStart;
    private float lastScrollV;
    private boolean scrolling;

    private long swipeCooldownUntil, clickSuppressUntil, swipeLabelUntil;
    private String swipeLabel = "";

    public synchronized void reset() {
        fu.reset();
        fv.reset();
        pCount = 0;
        pHead = 0;
        pinching = false;
        scrolling = false;
    }

    /**
     * @param lm  21 landmarks [i][0]=x, [i][1]=y in 0..1, or null if no hand
     * @param w   upright image width in pixels (for correct distances)
     * @param h   upright image height in pixels
     * @param now timestamp in milliseconds (monotonic)
     */
    public synchronized Result process(float[][] lm, int w, int h, long now) {
        Result r = new Result();

        if (lm == null || lm.length < 21 || w <= 0 || h <= 0) {
            reset();
            return r;
        }

        final float W = w, H = h;
        float handSize = dist(lm[0], lm[9], W, H);
        if (handSize < 4f) {
            reset();
            return r;
        }
        r.present = true;

        // Which fingers are extended (tip farther from wrist than the PIP joint).
        final int[][] fingers = {{8, 6}, {12, 10}, {16, 14}, {20, 18}};
        int extended = 0;
        boolean indexExtended = false;
        for (int i = 0; i < 4; i++) {
            boolean e = dist(lm[0], lm[fingers[i][0]], W, H)
                    > dist(lm[0], lm[fingers[i][1]], W, H) * 1.1f;
            if (e) {
                extended++;
                if (i == 0) indexExtended = true;
            }
        }

        // Pinch with hysteresis.
        float pinchRatio = dist(lm[4], lm[8], W, H) / handSize;
        boolean wasPinching = pinching;
        if (!pinching && pinchRatio < PINCH_ON) pinching = true;
        else if (pinching && pinchRatio > PINCH_OFF) pinching = false;

        // Live cursor from the index fingertip (mirrored for the front camera).
        float u = fu.filter(clamp01((1f - lm[8][0] - REACH_X0) / (REACH_X1 - REACH_X0)), now);
        float v = fv.filter(clamp01((lm[8][1] - REACH_Y0) / (REACH_Y1 - REACH_Y0)), now);
        // The same filtered index-finger cursor drives pointing and scrolling.

        if (pinching && !wasPinching) {
            pinchStart = now;
            lastScrollV = v;
            scrolling = false;
            r.pinchStarted = true;
        }

        // The index fingertip remains the cursor in normal, pinch, and scroll states.
        r.cursorX = u;
        r.cursorY = v;

        if (pinching) {
            // A quick pinch-release clicks. Holding beyond the delay enters scroll mode.
            if (!scrolling && now - pinchStart >= SCROLL_HOLD_MS) {
                scrolling = true;
                // Begin from the current cursor position so activation itself cannot jump.
                lastScrollV = v;
            }

            if (scrolling) {
                r.scrollDy = v - lastScrollV;
                lastScrollV = v;
                r.scrolling = true;
            }
        } else if (wasPinching) {
            // Never click on release if the sustained pinch already became a scroll.
            if (!scrolling && now >= clickSuppressUntil) {
                r.event = EVENT_CLICK;
            }
            scrolling = false;
        }
        r.pinching = pinching;

        // Swipe: open palm moving fast sideways.
        pushPalm(now, 1f - lm[9][0], lm[9][1]);
        if (!pinching && !wasPinching && extended >= 3 && now >= swipeCooldownUntil) {
            int ev = detectSwipe(now);
            if (ev != EVENT_NONE) {
                r.event = ev;
                swipeCooldownUntil = now + SWIPE_COOLDOWN_MS;
                clickSuppressUntil = now + CLICK_SUPPRESS_AFTER_SWIPE_MS;
                swipeLabelUntil = now + 600;
                swipeLabel = ev == EVENT_SWIPE_LEFT ? "SWIPE \u25C0" : "SWIPE \u25B6";
                pCount = 0;
            }
        }

        // Label for the on-screen readout.
        if (now < swipeLabelUntil) r.label = swipeLabel;
        else if (pinching) r.label = r.scrolling ? "SCROLL" : "PINCH";
        else if (extended == 0) r.label = "FIST";
        else if (extended >= 3) r.label = "PALM";
        else if (indexExtended && extended == 1) r.label = "POINT";
        else r.label = "HAND";

        return r;
    }

    // ---- swipe --------------------------------------------------------

    private int detectSwipe(long now) {
        int oldest = -1;
        for (int i = 0; i < pCount; i++) {
            int k = idx(pHead - 1 - i, PALM_N);
            if (now - pT[k] > SWIPE_WINDOW_MS) break;
            oldest = k;
        }
        if (oldest < 0) return EVENT_NONE;

        int newest = idx(pHead - 1, PALM_N);
        long span = pT[newest] - pT[oldest];
        float dx = pX[newest] - pX[oldest];
        float dy = pY[newest] - pY[oldest];

        if (span >= SWIPE_MIN_MS
                && Math.abs(dx) >= SWIPE_MIN_DX
                && Math.abs(dy) < 0.7f * Math.abs(dx)) {
            return dx < 0 ? EVENT_SWIPE_LEFT : EVENT_SWIPE_RIGHT;
        }
        return EVENT_NONE;
    }

    // ---- swipe history helpers ---------------------------------------

    private void pushPalm(long t, float x, float y) {
        pT[pHead] = t;
        pX[pHead] = x;
        pY[pHead] = y;
        pHead = (pHead + 1) % PALM_N;
        if (pCount < PALM_N) pCount++;
    }

    private static int idx(int i, int n) {
        return ((i % n) + n) % n;
    }

    private static float dist(float[] a, float[] b, float w, float h) {
        float dx = (a[0] - b[0]) * w;
        float dy = (a[1] - b[1]) * h;
        return (float) Math.sqrt(dx * dx + dy * dy);
    }

    private static float clamp01(float x) {
        return x < 0f ? 0f : (x > 1f ? 1f : x);
    }

    /** One-Euro filter: smooth when slow (no jitter), responsive when fast. */
    private static final class OneEuro {
        private static final float MIN_CUTOFF = 2.4f;
        private static final float BETA = 10f;
        private static final float D_CUTOFF = 1f;

        private boolean init;
        private float xPrev, dxPrev;
        private long tPrev;

        void reset() {
            init = false;
        }

        float filter(float x, long t) {
            if (!init) {
                init = true;
                xPrev = x;
                dxPrev = 0f;
                tPrev = t;
                return x;
            }
            float dt = (t - tPrev) / 1000f;
            if (dt < 1f / 120f) dt = 1f / 120f;
            if (dt > 0.1f) dt = 0.1f;
            tPrev = t;

            float dx = (x - xPrev) / dt;
            float aD = alpha(D_CUTOFF, dt);
            dxPrev = aD * dx + (1f - aD) * dxPrev;

            float cutoff = MIN_CUTOFF + BETA * Math.abs(dxPrev);
            float a = alpha(cutoff, dt);
            xPrev = a * x + (1f - a) * xPrev;
            return xPrev;
        }

        private static float alpha(float cutoff, float dt) {
            float tau = 1f / (2f * (float) Math.PI * cutoff);
            return 1f / (1f + tau / dt);
        }
    }
}
