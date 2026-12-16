package com.smartcut.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.net.Uri;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.LuminanceSource;
import com.google.zxing.MultiFormatReader;
import com.google.zxing.RGBLuminanceSource;
import com.google.zxing.Result;
import com.google.zxing.common.GlobalHistogramBinarizer;
import com.google.zxing.common.HybridBinarizer;

import java.io.IOException;
import java.io.InputStream;
import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;

/** Decodes a license QR code from a photo or picked image with zxing core (no camera library needed). */
public final class QrDecoder {
    private QrDecoder() {}

    /** Loads an image downscaled so its longer side is at most maxSide pixels. */
    public static Bitmap load(Context c, Uri uri, int maxSide) throws IOException {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        try (InputStream in = c.getContentResolver().openInputStream(uri)) {
            BitmapFactory.decodeStream(in, null, o);
        }
        if (o.outWidth <= 0 || o.outHeight <= 0) throw new IOException("The file is not an image.");
        int sample = 1;
        while (Math.max(o.outWidth, o.outHeight) / (sample * 2) >= maxSide) sample *= 2;
        BitmapFactory.Options o2 = new BitmapFactory.Options();
        o2.inSampleSize = sample;
        try (InputStream in = c.getContentResolver().openInputStream(uri)) {
            Bitmap b = BitmapFactory.decodeStream(in, null, o2);
            if (b == null) throw new IOException("The image could not be read.");
            int side = Math.max(b.getWidth(), b.getHeight());
            if (side > maxSide) {
                float f = (float) maxSide / side;
                Bitmap s = Bitmap.createScaledBitmap(b, Math.round(b.getWidth() * f), Math.round(b.getHeight() * f), true);
                if (s != b) b.recycle();
                b = s;
            }
            return b;
        }
    }

    /** Returns the decoded text or null. Tries both binarizers, inverted colours, rotations and a smaller scale. */
    public static String decode(Bitmap bmp) {
        Map<DecodeHintType, Object> hints = new EnumMap<>(DecodeHintType.class);
        hints.put(DecodeHintType.TRY_HARDER, Boolean.TRUE);
        hints.put(DecodeHintType.POSSIBLE_FORMATS, Collections.singletonList(BarcodeFormat.QR_CODE));
        hints.put(DecodeHintType.CHARACTER_SET, "UTF-8");
        Bitmap[] scales = {bmp, Bitmap.createScaledBitmap(bmp, Math.max(1, bmp.getWidth() / 2), Math.max(1, bmp.getHeight() / 2), true)};
        for (Bitmap b : scales)
            for (int rot : new int[]{0, 90, 180, 270}) {
                Bitmap r = rot == 0 ? b : rotate(b, rot);
                String s = tryDecode(r, hints);
                if (s != null) return s;
            }
        return null;
    }

    private static Bitmap rotate(Bitmap b, int deg) {
        Matrix m = new Matrix();
        m.postRotate(deg);
        return Bitmap.createBitmap(b, 0, 0, b.getWidth(), b.getHeight(), m, true);
    }

    private static String tryDecode(Bitmap b, Map<DecodeHintType, Object> hints) {
        int w = b.getWidth(), h = b.getHeight();
        int[] px = new int[w * h];
        b.getPixels(px, 0, w, 0, 0, w, h);
        LuminanceSource src = new RGBLuminanceSource(w, h, px);
        for (LuminanceSource s : new LuminanceSource[]{src, src.invert()}) {
            for (int k = 0; k < 2; k++) {
                BinaryBitmap bb = new BinaryBitmap(k == 0 ? new HybridBinarizer(s) : new GlobalHistogramBinarizer(s));
                try {
                    MultiFormatReader reader = new MultiFormatReader();
                    Result r = reader.decode(bb, hints);
                    if (r != null && r.getText() != null) return r.getText();
                } catch (Exception ignored) {
                    // not found with this variant
                }
            }
        }
        return null;
    }
}
