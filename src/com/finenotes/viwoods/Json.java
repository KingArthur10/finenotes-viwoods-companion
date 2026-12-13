package com.finenotes.viwoods;

import android.graphics.Color;
import android.graphics.Rect;
import org.json.JSONArray;
import org.json.JSONObject;

/** Reading FineNotes' requests and writing replies. */
final class Json {
    private Json() {}

    static String quote(String s) {
        return JSONObject.quote(s == null ? "" : s);
    }

    /** `[[left, top, right, bottom], …]` in screen px; anything malformed or empty is left out. */
    static Rect[] rects(JSONArray a) {
        if (a == null) return new Rect[0];
        java.util.ArrayList<Rect> out = new java.util.ArrayList<>();
        for (int i = 0; i < a.length(); i++) {
            JSONArray r = a.optJSONArray(i);
            if (r == null || r.length() != 4) continue;
            Rect rect = new Rect((int) Math.floor(r.optDouble(0)), (int) Math.floor(r.optDouble(1)),
                    (int) Math.ceil(r.optDouble(2)), (int) Math.ceil(r.optDouble(3)));
            if (rect.width() > 0 && rect.height() > 0 && rect.width() < 100_000 && rect.height() < 100_000) out.add(rect);
        }
        return out.toArray(new Rect[0]);
    }

    /** `#rrggbb`, else black. */
    static int color(String s) {
        try {
            if (s != null && s.matches("#[0-9a-fA-F]{6}")) return Color.parseColor(s);
        } catch (IllegalArgumentException ignored) {
            // black, below
        }
        return Color.BLACK;
    }
}
