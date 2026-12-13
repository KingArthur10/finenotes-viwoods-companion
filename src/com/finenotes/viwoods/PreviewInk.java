package com.finenotes.viwoods;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Rect;
import android.hardware.display.DisplayManager;
import android.os.SystemClock;
import android.os.enote.ENoteSetting;
import android.os.enote.ENoteWritingInputListener;
import android.util.Log;
import android.view.Display;
import android.view.Surface;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.LockSupport;

/**
 * Preview ink on Viwoods' fast-ink engine (android.os.enote, libpaintworker).
 *
 * The engine reads the pen straight from the digitizer and hands each
 * sample to {@link #onInput}; this draws the stroke into a screen-sized
 * bitmap and asks the engine to put the changed part on the panel at once
 * ({@code renderWriting}), well before Obsidian has drawn it. FineNotes,
 * which still gets the pen through Android and draws and saves the real
 * stroke, then asks for the preview to be cleared ({@link #clear}).
 *
 * Fail-safe: it draws only while FineNotes has said where (regions) and
 * keeps saying so (the state expires), only while Obsidian is the app in
 * front, only upright, only the pen's tip (not its eraser end or with a
 * side button held), and only strokes that start inside a region.
 */
final class PreviewInk implements ENoteWritingInputListener {
    static final String TAG = "FNViwoods";
    static final String OBSIDIAN = "md.obsidian";

    private final Context context;
    private ENoteSetting enote;
    private Bitmap bitmap;
    private Canvas canvas;
    private final Paint pen = new Paint();
    private final Paint eraser = new Paint();

    // What FineNotes asked for (guarded by this).
    private Rect[] regions = new Rect[0];
    private final Path clip = new Path();
    private long expiresAt = 0;
    /** When FineNotes last said anything about where to draw. */
    private long lastStateAt = 0;
    /** How long the engine is kept after FineNotes last asked for it, ms. */
    static final long RELEASE_AFTER_MS = 60_000;
    private boolean writing = false;

    // What the device is doing (written by tick(), read on the engine's thread).
    private volatile boolean obsidianInFront = false;
    private volatile boolean upright = true;

    // The stroke under way (guarded by this): its points, screen px.
    private boolean inStroke = false;
    private int[] points = new int[512];
    private int count = 0;
    /** All the preview on the panel since the last clear of everything. */
    private final Rect shown = new Rect();
    /** Drawn into the bitmap but not yet put on the panel. */
    private final Rect pending = new Rect();
    private long lastRenderNs = 0;
    /**
     * The least time between two renders of the stroke under way, ns. The
     * pen gives about a sample a millisecond and each render costs about
     * as much whatever its size, so rendering every sample falls behind a
     * quick, large stroke; several samples go out as one.
     */
    static final long RENDER_EVERY_NS = 5_000_000;
    /**
     * The most a clear puts on the panel in one go, px². A render costs
     * about 0.15 µs a px² besides its 1.3 ms, so the clear of a big stroke
     * all at once (half a million px²) kept the pen waiting 70 ms; in
     * pieces this size it waits 5 ms at most.
     */
    static final int CLEAR_PIECE_PX = 32_768;
    /** Pen samples waiting for the lock: a clear lets them in between its pieces. */
    private final AtomicInteger inputWaiting = new AtomicInteger();
    /** For looking whether a piece holds any preview. */
    private int[] scan = new int[CLEAR_PIECE_PX];

    // For /v1/status.
    volatile String error = null;
    volatile int engineVersion = -1;
    volatile int strokesDrawn = 0;
    volatile int strokesRefused = 0;
    volatile String lastRefusal = "";
    volatile int[] lastStrokeStart = null;
    volatile long lastStrokeAt = 0;

    PreviewInk(Context context) {
        this.context = context;
        pen.setColor(Color.BLACK);
        pen.setStrokeWidth(3f);
        pen.setStyle(Paint.Style.STROKE);
        pen.setStrokeCap(Paint.Cap.ROUND);
        pen.setStrokeJoin(Paint.Join.ROUND);
        // Crisp: an e-ink panel dithers the greys antialiasing makes.
        pen.setAntiAlias(false);
        eraser.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.CLEAR));
        eraser.setStyle(Paint.Style.FILL);
    }

    /**
     * Start the engine, if it is not running. False, with {@link #error}
     * set, where it cannot. Started on FineNotes' first request, not with
     * the app: until then the engine reads no pen and holds no memory.
     */
    synchronized boolean start() {
        if (enote != null) return true;
        try {
            enote = ENoteSetting.getInstance(context.getApplicationContext());
            engineVersion = enote.getWritingVersion();
            Display display = context.getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY);
            android.graphics.Point size = new android.graphics.Point();
            display.getRealSize(size);
            int w = Math.min(size.x, size.y), h = Math.max(size.x, size.y);
            bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            bitmap.eraseColor(Color.TRANSPARENT);
            canvas = new Canvas(bitmap);
            int init = enote.initWriting();
            enote.setWritingJavaBitmap(bitmap, 0, 0, 0);
            enote.setWritingInputlistener(this);
            Log.i(TAG, "engine " + engineVersion + " ready, initWriting=" + init + ", bitmap " + w + "x" + h);
            error = null;
            return true;
        } catch (Throwable t) {
            error = String.valueOf(t);
            enote = null;
            Log.e(TAG, "engine start failed", t);
            return false;
        }
    }

    /** Release the engine: its pen reading, its surface and the bitmap. */
    synchronized void stop() {
        if (enote == null) return;
        try {
            off();
            enote.setWritingInputlistener(null);
            enote.releaseWritingJavaBitmap();
            enote.exitWriting();
        } catch (Throwable t) {
            Log.e(TAG, "engine stop", t);
        }
        enote = null;
        canvas = null;
        if (bitmap != null) bitmap.recycle();
        bitmap = null;
        Log.i(TAG, "engine released");
    }

    /** Whether preview ink can be drawn: the engine runs, or has not failed to start. */
    boolean ready() {
        return error == null;
    }

    /** How long to wait before the next {@link #tick}, ms: often while drawing, seldom while idle. */
    long tickDelay() {
        return writing ? 300 : 2000;
    }

    /**
     * FineNotes' state: where preview ink may start and be drawn (screen
     * px), in what colour and width, for how long without a word more.
     * No regions: off.
     */
    synchronized void setState(Rect[] regions, int color, float width, long ttlMs) {
        lastStateAt = SystemClock.uptimeMillis();
        if (regions.length > 0 && !start()) return;
        if (enote == null) return;
        this.regions = regions;
        clip.reset();
        for (Rect r : regions) clip.addRect(r.left, r.top, r.right, r.bottom, Path.Direction.CW);
        pen.setColor(color | 0xff000000);
        pen.setStrokeWidth(Math.max(1f, Math.min(width, 40f)));
        expiresAt = SystemClock.uptimeMillis() + Math.max(500, Math.min(ttlMs, 15000));
        if (regions.length == 0) {
            off();
            return;
        }
        if (!writing) {
            try {
                enote.setWritingEnabled(true);
                writing = true;
            } catch (Throwable t) {
                error = String.valueOf(t);
                Log.e(TAG, "setWritingEnabled", t);
            }
        }
    }

    /** Stop drawing and take every bit of preview off the panel. */
    synchronized void off() {
        regions = new Rect[0];
        clip.reset();
        clearAll();
        if (writing && enote != null) {
            try {
                enote.setWritingEnabled(false);
            } catch (Throwable t) {
                Log.e(TAG, "setWritingEnabled(false)", t);
            }
        }
        writing = false;
    }

    /** Every few hundred ms: what is in front, which way up, and whether FineNotes is still there. */
    void tick() {
        boolean active;
        synchronized (this) {
            active = writing;
            if (!active) {
                if (enote != null && SystemClock.uptimeMillis() - lastStateAt > RELEASE_AFTER_MS) stop();
                return;
            }
        }
        checkDevice();
        synchronized (this) {
            boolean expired = SystemClock.uptimeMillis() > expiresAt;
            if (writing && (expired || !obsidianInFront || !upright)) off();
        }
    }

    /**
     * Look what is in front and which way up the tablet is: before a state
     * is applied, and while drawing. Outside the lock, as it asks the system.
     */
    void checkDevice() {
        try {
            String top = ENoteSetting.getInstance(context.getApplicationContext()).getTopActivityName();
            obsidianInFront = top != null && top.contains(OBSIDIAN);
        } catch (Throwable t) {
            obsidianInFront = false;
        }
        try {
            Display d = context.getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY);
            upright = d.getRotation() == Surface.ROTATION_0;
        } catch (Throwable t) {
            upright = false;
        }
    }

    /** Take the preview off the panel within these rects (screen px); the stroke under way stays. */
    void clear(Rect[] rects) {
        for (Rect r : rects) clearInPieces(r);
    }

    /** Take all the preview off the panel. */
    synchronized void clearAll() {
        if (canvas == null || shown.isEmpty()) return;
        Rect c = new Rect(shown);
        shown.setEmpty();
        clearInPieces(c);
    }

    /**
     * Clear `r` a band at a time, skipping bands with no preview in them,
     * and let the pen in between bands: a stroke under way is never held
     * up for more than a band. (Called with the lock held, from clearAll,
     * the bands still go one by one but the pen waits: nothing is drawn
     * then anyway.)
     */
    private void clearInPieces(Rect r) {
        Rect c = new Rect(r);
        synchronized (this) {
            if (bitmap == null || !c.intersect(0, 0, bitmap.getWidth(), bitmap.getHeight())) return;
        }
        int rows = Math.max(1, CLEAR_PIECE_PX / c.width());
        for (int top = c.top; top < c.bottom; top += rows) {
            Rect piece = new Rect(c.left, top, c.right, Math.min(c.bottom, top + rows));
            synchronized (this) {
                if (canvas == null) return;
                if (!hasInk(piece)) continue;
                canvas.drawRect(piece, eraser);
                if (inStroke) drawPoints(piece);
                render(piece);
            }
            letPenIn();
        }
    }

    /** Whether the bitmap has any preview within `r`. */
    private boolean hasInk(Rect r) {
        int n = r.width() * r.height();
        if (scan.length < n) scan = new int[n];
        bitmap.getPixels(scan, 0, r.width(), r.left, r.top, r.width(), r.height());
        for (int i = 0; i < n; i++) if (scan[i] != 0) return true;
        return false;
    }

    /** Wait, a little at most, while pen samples are queued for the lock. */
    private void letPenIn() {
        if (Thread.holdsLock(this)) return;
        long until = System.nanoTime() + 3_000_000;
        while (inputWaiting.get() > 0 && System.nanoTime() < until) LockSupport.parkNanos(100_000);
    }

    /** A pen sample from the engine, on its own thread. */
    @Override
    public void onInput(int x, int y, int pressure, float tilt, int toolType, int action, int actionButton, int buttonState) {
        long asked = System.nanoTime();
        inputWaiting.incrementAndGet();
        synchronized (this) {
            inputWaiting.decrementAndGet();
            long waited = System.nanoTime() - asked;
            if (waited > 10_000_000) Log.d(TAG, "a pen sample waited " + waited / 1_000_000 + " ms");
            boolean up = action == 1 || action == 3; // ACTION_UP, ACTION_CANCEL
            boolean contact = (action == 0 || action == 2) && pressure > 0; // ACTION_DOWN, ACTION_MOVE
            if (up) {
                endStroke();
                return;
            }
            if (!contact) return; // hovering
            if (!inStroke) {
                if (count < 0) return; // a refused stroke goes on: still none
                String refusal = refusal(x, y, toolType, buttonState);
                if (refusal != null) {
                    if (!refusal.equals(lastRefusal)) Log.d(TAG, "no preview: " + refusal);
                    lastRefusal = refusal;
                    count = -1; // refused until the pen lifts
                    return;
                }
                beginStroke(x, y);
                return;
            }
            addPoint(x, y);
            flush(false);
        }
    }

    /** Why a stroke starting here gets no preview, or null. */
    private String refusal(int x, int y, int toolType, int buttonState) {
        if (canvas == null) return "engine not ready";
        if (!writing || regions.length == 0) return "off";
        if (SystemClock.uptimeMillis() > expiresAt) return "FineNotes went quiet";
        if (!obsidianInFront) return "Obsidian not in front";
        if (!upright) return "not upright";
        if (toolType == 4 || buttonState != 0) return "eraser end or side button";
        for (Rect r : regions) if (r.contains(x, y)) return null;
        return "outside the page";
    }

    private void beginStroke(int x, int y) {
        inStroke = true;
        count = 0;
        push(x, y);
        lastStrokeStart = new int[] {x, y};
        lastStrokeAt = SystemClock.uptimeMillis();
        try {
            enote.onWritingStart();
        } catch (Throwable t) {
            Log.e(TAG, "onWritingStart", t);
        }
        segment(x, y, x, y);
    }

    private void addPoint(int x, int y) {
        int px = points[2 * (count - 1)], py = points[2 * (count - 1) + 1];
        if (px == x && py == y) return;
        push(x, y);
        segment(px, py, x, y);
    }

    private void endStroke() {
        if (inStroke) {
            flush(true);
            strokesDrawn++;
            try {
                enote.onWritingEnd();
            } catch (Throwable t) {
                Log.e(TAG, "onWritingEnd", t);
            }
        } else if (count < 0) {
            strokesRefused++;
        }
        inStroke = false;
        count = 0;
    }

    private void push(int x, int y) {
        if (2 * count + 2 > points.length) points = java.util.Arrays.copyOf(points, points.length * 2);
        points[2 * count] = x;
        points[2 * count + 1] = y;
        count++;
    }

    /** Draw one segment, within the regions, and put it on the panel. */
    private void segment(int ax, int ay, int bx, int by) {
        canvas.save();
        canvas.clipPath(clip);
        canvas.drawLine(ax, ay, bx, by, pen);
        canvas.restore();
        int pad = (int) Math.ceil(pen.getStrokeWidth() / 2f) + 2;
        Rect dirty = new Rect(Math.min(ax, bx) - pad, Math.min(ay, by) - pad, Math.max(ax, bx) + pad, Math.max(ay, by) + pad);
        if (!dirty.intersect(0, 0, bitmap.getWidth(), bitmap.getHeight())) return;
        shown.union(dirty);
        pending.union(dirty);
        if (count == 1) flush(true); // the stroke's first dot: at once
    }

    /** Put what is drawn but not shown on the panel: now, or once it has been long enough since the last time. */
    private void flush(boolean now) {
        if (pending.isEmpty()) return;
        long t = System.nanoTime();
        if (!now && t - lastRenderNs < RENDER_EVERY_NS) return;
        render(pending);
        pending.setEmpty();
        lastRenderNs = t;
    }

    /** Redraw the stroke under way within `r` and the regions (after a clear there). */
    private void drawPoints(Rect r) {
        canvas.save();
        canvas.clipRect(r);
        canvas.clipPath(clip);
        int pad = (int) Math.ceil(pen.getStrokeWidth() / 2f) + 2;
        for (int i = 1; i < count; i++) {
            int ax = points[2 * i - 2], ay = points[2 * i - 1], bx = points[2 * i], by = points[2 * i + 1];
            if (Math.max(ax, bx) + pad < r.left || Math.min(ax, bx) - pad > r.right
                    || Math.max(ay, by) + pad < r.top || Math.min(ay, by) - pad > r.bottom) continue;
            canvas.drawLine(ax, ay, bx, by, pen);
        }
        if (count == 1) canvas.drawPoint(points[0], points[1], pen);
        canvas.restore();
    }

    private void render(Rect r) {
        try {
            enote.renderWriting(r);
        } catch (Throwable t) {
            Log.e(TAG, "renderWriting", t);
        }
    }

    synchronized String statusJson() {
        StringBuilder s = new StringBuilder();
        s.append("{\"ready\":").append(ready());
        s.append(",\"engine\":").append(engineVersion);
        s.append(",\"writing\":").append(writing);
        s.append(",\"obsidianInFront\":").append(obsidianInFront);
        s.append(",\"upright\":").append(upright);
        s.append(",\"regions\":").append(regions.length);
        s.append(",\"expiresInMs\":").append(Math.max(0, expiresAt - SystemClock.uptimeMillis()));
        s.append(",\"strokesDrawn\":").append(strokesDrawn);
        s.append(",\"strokesRefused\":").append(strokesRefused);
        s.append(",\"lastRefusal\":").append(Json.quote(lastRefusal));
        int[] start = lastStrokeStart;
        if (start != null) {
            s.append(",\"lastStroke\":{\"x\":").append(start[0]).append(",\"y\":").append(start[1]);
            s.append(",\"agoMs\":").append(SystemClock.uptimeMillis() - lastStrokeAt).append('}');
        }
        if (error != null) s.append(",\"error\":").append(Json.quote(error));
        return s.append('}').toString();
    }
}
