package android.os.enote;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Rect;

/**
 * Compile-time stub of Viwoods' framework class (framework.jar on the
 * tablet, firmware of 2026-11). Never packaged: at run time the tablet's
 * own class is used. Signatures read from the tablet's framework.jar.
 */
public class ENoteSetting {
    public static ENoteSetting getInstance(Context context) { throw new RuntimeException("stub"); }
    public void setApplicationContext(Context context) { throw new RuntimeException("stub"); }
    public int initWriting() { throw new RuntimeException("stub"); }
    public void exitWriting() { throw new RuntimeException("stub"); }
    public boolean isWritingEnable() { throw new RuntimeException("stub"); }
    public void setWritingEnabled(boolean enabled) { throw new RuntimeException("stub"); }
    public void setWritingJavaBitmap(Bitmap bitmap, int left, int top, int rotation) { throw new RuntimeException("stub"); }
    public void releaseWritingJavaBitmap() { throw new RuntimeException("stub"); }
    public void setWritingInputlistener(ENoteWritingInputListener listener) { throw new RuntimeException("stub"); }
    public void renderWriting(Rect rect) { throw new RuntimeException("stub"); }
    public void onWritingStart() { throw new RuntimeException("stub"); }
    public void onWritingEnd() { throw new RuntimeException("stub"); }
    public int getWritingVersion() { throw new RuntimeException("stub"); }
    public String getTopActivityName() { throw new RuntimeException("stub"); }
}
