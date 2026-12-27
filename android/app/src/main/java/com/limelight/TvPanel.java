package com.limelight;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.widget.LinearLayout;
import android.widget.TextView;

class TvPanel {
    final Activity activity;
    static final int WHITE = 0xfff2f5fa, MUTED = 0xffa5b1c2, BLUE = 0xff4d9fff, GREEN = 0xff3dd68c;
    static final int FILL = -1, WRAP = -2;

    TvPanel(Activity activity) {
        this.activity = activity;
    }

    int dp(int size) {
        return size < 0 ? size : Math.round(size * activity.getResources().getDisplayMetrics().density);
    }

    LinearLayout box(boolean horizontal) {
        LinearLayout l = new LinearLayout(activity);
        l.setOrientation(horizontal ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    <T extends View> T add(LinearLayout parent, T child, int width, int height, int gap) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(width), dp(height));
        if (width == 0 || height == 0) lp.weight = 1;
        if (parent.getOrientation() == LinearLayout.HORIZONTAL) lp.leftMargin = dp(gap);
        else lp.topMargin = dp(gap);
        parent.addView(child, lp);
        return child;
    }

    TextView label(String text, int size, int color) {
        TextView t = new TextView(activity);
        t.setText(text);
        t.setTextColor(color);
        t.setTextSize(TypedValue.COMPLEX_UNIT_DIP, size);
        t.setGravity(Gravity.CENTER_VERTICAL);
        t.setTypeface(Typeface.create(size >= 32 ? "sans-serif-light" : "sans-serif", Typeface.NORMAL));
        return t;
    }

    GradientDrawable surface(int fill, int stroke) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(fill);
        bg.setCornerRadius(dp(10));
        bg.setStroke(dp(2), stroke);
        return bg;
    }

    TextView button(String title, Runnable click) {
        TextView b = label(title, 15, WHITE);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(14), 0, dp(14), 0);
        b.setFocusable(true);
        b.setOnClickListener(v -> click.run());
        style(b, 0xee191e27, 0);
        return b;
    }

    void style(View v, int fill, int border) {
        StateListDrawable bg = new StateListDrawable();
        bg.addState(new int[]{android.R.attr.state_pressed}, surface(0xff13447d, WHITE));
        bg.addState(new int[]{android.R.attr.state_focused}, surface(0xff1259a9, 0xffb7d6ff));
        bg.addState(new int[]{}, surface(fill, border));
        v.setBackground(bg);
    }

    Dialog panel(LinearLayout content, int width, int gravity) {
        Dialog dialog = new Dialog(activity, android.R.style.Theme_Material_Dialog_NoActionBar);
        Window window = dialog.getWindow();
        window.setBackgroundDrawable(surface(0xfc0e1014, 0xff242c38));
        window.setGravity(gravity);
        window.setDimAmount(.65f);
        content.setPadding(dp(28), dp(26), dp(28), dp(26));
        dialog.setContentView(content);
        dialog.setCanceledOnTouchOutside(false);
        dialog.show();
        window.setLayout(Math.min(dp(width), activity.getResources().getDisplayMetrics().widthPixels - dp(48)), WRAP);
        return dialog;
    }

    Dialog prompt(String title, String detail, String actionOrCode, Runnable confirm) {
        LinearLayout content = box(false);
        add(content, label(title, 25, WHITE), FILL, WRAP, 0);
        android.widget.ScrollView info = add(content, new android.widget.ScrollView(activity), FILL, WRAP, 12);
        TextView message = label(detail, 16, MUTED);
        info.addView(message);
        message.measure(View.MeasureSpec.makeMeasureSpec(dp(450), View.MeasureSpec.AT_MOST),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        if (message.getMeasuredHeight() > dp(170)) info.getLayoutParams().height = dp(170);
        boolean pin = confirm == null && actionOrCode != null;
        if (pin) {
            LinearLayout digits = add(content, box(true), FILL, 76, 20);
            digits.setGravity(Gravity.CENTER);
            for (char c : actionOrCode.toCharArray()) {
                TextView digit = add(digits, label(String.valueOf(c), 42, WHITE), 62, FILL, 8);
                digit.setGravity(Gravity.CENTER);
                digit.setBackground(surface(0xff182336, 0xff33527b));
            }
        }
        LinearLayout actions = add(content, box(true), FILL, 44, 22);
        Dialog dialog = panel(content, 520, Gravity.CENTER);
        if (pin) windowSecure(dialog);
        TextView cancel = add(actions, button(pin ? "Отменить сопряжение" : "Назад", dialog::cancel), WRAP, FILL, 0);
        cancel.requestFocus();
        if (confirm != null) add(actions, button(actionOrCode, () -> {
            dialog.dismiss();
            confirm.run();
        }), WRAP, FILL, 10);
        return dialog;
    }

    private void windowSecure(Dialog dialog) {
        dialog.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
    }
}
