package dev.yuvaan.carhome;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;

import java.io.File;

// The owner's own car, seen from behind, instead of the drawn one. The picture
// shows a number plate, so it lives on the box in
// Android/data/dev.yuvaan.carhome/files/car/car.png, not in the app.
//
// front-dark.png and front-lit.png, the same view with its headlights off and
// on, are for the hello. Without them the hello uses car.png too.
//
// It has its light and its reflection on the floor painted in, so the car
// itself is only a part of the picture.
final class CarPhoto {
    private static final float CAR = 0.814f, TYRES = 0.78f; // of its width, of its height
    // The tail lights, as parts of the car's own width and height.
    static final float LAMP_X = 0.36f, LAMP_Y = 0.436f; // LAMP_X: from the middle

    static final float HEAD_X = 0.43f, HEAD_Y = 0.518f; // the headlights, likewise

    private final Bitmap picture;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final RectF at = new RectF();

    private CarPhoto(Bitmap picture) {
        this.picture = picture;
        picture.setHasMipMap(true); // drawn at a quarter of its size
    }

    // Null when there is no such photo: draw the car instead.
    static CarPhoto load(Context c, String name) {
        File dir = c.getExternalFilesDir("car");
        Bitmap b = dir == null ? null : BitmapFactory.decodeFile(new File(dir, name).getPath());
        return b == null ? null : new CarPhoto(b);
    }

    // Of the car, down to its tyres.
    float height(float width) { return width / CAR * picture.getHeight() / picture.getWidth() * TYRES; }

    void draw(Canvas c, float mid, float bottom, float width, int alpha) {
        float w = width / CAR, h = w * picture.getHeight() / picture.getWidth(), top = bottom - h * TYRES;
        at.set(mid - w / 2, top, mid + w / 2, top + h);
        paint.setAlpha(alpha);
        c.drawBitmap(picture, null, at, paint);
    }
}
