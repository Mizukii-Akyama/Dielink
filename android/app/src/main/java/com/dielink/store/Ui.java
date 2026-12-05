package com.dielink.store;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Цвета и элементы оформления. */
final class Ui {
    final Context context;
    final boolean dark;
    final int background, surface, text, secondary, accent, onAccent, tonal;

    Ui(Context context, boolean dark) {
        this.context = context;
        this.dark = dark;
        background = Color.parseColor(dark ? "#0E0E16" : "#F6F5FC");
        surface = Color.parseColor(dark ? "#1A1A27" : "#FFFFFF");
        text = Color.parseColor(dark ? "#F1F0FA" : "#17162A");
        secondary = Color.parseColor(dark ? "#9C9AB5" : "#6B6985");
        accent = Color.parseColor(dark ? "#A99BFF" : "#5B45E0");
        onAccent = Color.parseColor(dark ? "#17102F" : "#FFFFFF");
        tonal = Color.parseColor(dark ? "#2A2645" : "#ECE9FD");
    }

    GradientDrawable gradient(int radius) {
        GradientDrawable drawable = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{Color.parseColor("#6D3DF5"), Color.parseColor("#2F7BF6")});
        drawable.setCornerRadius(dp(radius));
        return drawable;
    }

    int dp(int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    LinearLayout column() {
        LinearLayout layout = new LinearLayout(context);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    LinearLayout row() {
        LinearLayout layout = new LinearLayout(context);
        layout.setGravity(Gravity.CENTER_VERTICAL);
        return layout;
    }

    TextView label(String value, int size, int color) {
        TextView view = new TextView(context);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        return view;
    }

    TextView title(String value, int size) {
        TextView view = label(value, size, text);
        view.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return view;
    }

    GradientDrawable shape(int color, int radius) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dp(radius));
        return drawable;
    }

    RippleDrawable ripple(int color, int radius) {
        return new RippleDrawable(ColorStateList.valueOf(0x33888888), shape(color, radius), shape(Color.WHITE, radius));
    }

    TextView pill(String value, boolean filled, View.OnClickListener action) {
        TextView view = title(value, 14);
        view.setGravity(Gravity.CENTER);
        view.setTextColor(filled ? onAccent : accent);
        view.setBackground(ripple(filled ? accent : tonal, 24));
        view.setPadding(dp(18), dp(11), dp(18), dp(11));
        view.setOnClickListener(action);
        return view;
    }

    /** Значок-буква: у сервера нет картинок, поэтому цвет выбирается по названию. */
    TextView icon(String name, int size) {
        String[] colors = {"#6D3DF5", "#2F7BF6", "#E0478C", "#0E9F8A", "#E0722F", "#4451C9", "#B23BC4"};
        String letter = name.isEmpty() ? "?"
                : new String(Character.toChars(name.codePointAt(0))).toUpperCase();
        TextView view = title(letter, size * 2 / 5);
        view.setTextColor(Color.WHITE);
        view.setGravity(Gravity.CENTER);
        view.setBackground(shape(Color.parseColor(colors[Math.floorMod(name.hashCode(), colors.length)]), size / 4));
        view.setLayoutParams(new LinearLayout.LayoutParams(dp(size), dp(size)));
        return view;
    }
}
