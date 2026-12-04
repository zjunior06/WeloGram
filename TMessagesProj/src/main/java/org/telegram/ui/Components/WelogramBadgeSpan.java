package org.telegram.ui.Components;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ReplacementSpan;

import androidx.core.content.ContextCompat;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.R;

public final class WelogramBadgeSpan extends ReplacementSpan {
    private final Drawable icon;
    private final int size;
    private final int gap = AndroidUtilities.dp(4);
    private final RectF bounds = new RectF();

    public WelogramBadgeSpan(Context context, int sizeDp) {
        size = AndroidUtilities.dp(sizeDp);
        icon = ContextCompat.getDrawable(context, R.drawable.welogram_name_badge).mutate();
    }

    public CharSequence appendTo(CharSequence label) {
        SpannableStringBuilder text = new SpannableStringBuilder(label);
        int start = text.length();
        text.append('￼');
        text.setSpan(this, start, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return text;
    }

    public int width() {
        return size + gap;
    }

    public void clearBounds() {
        bounds.setEmpty();
    }

    public boolean contains(float x, float y) {
        return !bounds.isEmpty() && x >= bounds.left - gap && x <= bounds.right + gap
                && y >= bounds.top - gap && y <= bounds.bottom + gap;
    }

    @Override
    public int getSize(Paint paint, CharSequence text, int start, int end, Paint.FontMetricsInt metrics) {
        return width();
    }

    @Override
    public void draw(Canvas canvas, CharSequence text, int start, int end, float x,
                     int top, int baseline, int bottom, Paint paint) {
        int left = Math.round(x) + gap / 2;
        int center = baseline + Math.round((paint.ascent() + paint.descent()) / 2);
        int iconTop = center - size / 2;
        icon.setBounds(left, iconTop, left + size, iconTop + size);
        bounds.set(icon.getBounds());
        icon.setAlpha(paint.getAlpha());
        icon.draw(canvas);
    }
}
