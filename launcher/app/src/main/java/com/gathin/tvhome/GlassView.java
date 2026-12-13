package com.gathin.tvhome;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.View;

/**
 * Material 3 crimson-red focus highlight and outer glow that springs cleanly between tiles.
 */
public class GlassView extends View {

    private static final int DEFAULT_CRIMSON = 0xFFEF4444;

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint specular = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rim = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final float density;
    private float radius;
    private int glowRgb = DEFAULT_CRIMSON & 0xFFFFFF;
    private int glowAlpha = 0x7A;
    private boolean flat;
    private boolean halo;

    public GlassView(Context context, AttributeSet attrs) {
        super(context, attrs);
        density = getResources().getDisplayMetrics().density;
        radius = 20f * density;
        rim.setStyle(Paint.Style.STROKE);
        rim.setStrokeWidth(2.5f * density);
        rim.setColor(DEFAULT_CRIMSON);
        glow.setStyle(Paint.Style.STROKE);
        setLayerType(LAYER_TYPE_HARDWARE, null);
    }

    /** Tints the rim and outer glow; 0 restores the default crimson-red Material 3 focus border. */
    void setAccent(int argb) {
        int c = argb == 0 ? DEFAULT_CRIMSON : argb;
        glowRgb = c & 0xFFFFFF;
        glowAlpha = 0x7A;
        rim.setColor(0xFF000000 | glowRgb);
        invalidate();
    }

    /** One of Config's GLASS_* styles. */
    void setStyle(String style) {
        flat = Config.GLASS_RIM.equals(style) || Config.GLASS_HALO.equals(style);
        halo = Config.GLASS_HALO.equals(style);
        rim.setStrokeWidth((flat ? 2.5f : 2.25f) * density);
        invalidate();
    }

    void setRadius(float px) {
        radius = px;
        invalidate();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        fill.setShader(new LinearGradient(0, 0, 0, h, 0x24EF4444, 0x0AEF4444, Shader.TileMode.CLAMP));
        specular.setShader(new LinearGradient(0, 0, 0, h * 0.40f, 0x33FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float inset = 6f * density;
        rect.set(inset, inset, getWidth() - inset, getHeight() - inset);

        if (!flat || halo) {
            int rings = 10;
            float step = inset / rings;
            int alpha = flat ? glowAlpha / 2 : glowAlpha;
            glow.setStrokeWidth(step + 0.5f);
            for (int i = 0; i < rings; i++) {
                float o = step * (i + 0.5f);
                float t = 1f - (float) i / rings;
                glow.setColor(Math.round(alpha * t) << 24 | glowRgb);
                canvas.drawRoundRect(rect.left - o, rect.top - o, rect.right + o, rect.bottom + o, radius + o, radius + o, glow);
            }
        }
        if (!flat) {
            canvas.drawRoundRect(rect, radius, radius, fill);
            canvas.save();
            canvas.clipRect(rect.left, rect.top, rect.right, rect.top + rect.height() * 0.40f);
            canvas.drawRoundRect(rect, radius, radius, specular);
            canvas.restore();
        }
        canvas.drawRoundRect(rect, radius, radius, rim);
    }
}
