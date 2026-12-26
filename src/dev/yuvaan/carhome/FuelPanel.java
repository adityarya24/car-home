package dev.yuvaan.carhome;

import android.app.DatePickerDialog;
import android.content.Context;
import android.graphics.Color;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.time.LocalDate;
import java.util.Locale;

// Over the whole home screen: what the fuel is doing and the papers on the
// left, a new fill with big number keys on the right.
final class FuelPanel extends FrameLayout {
    private static final int TILE = Color.rgb(27, 33, 45), PICKED = Color.rgb(43, 74, 128), GO = Color.rgb(35, 120, 82),
            DIM = Color.rgb(174, 182, 196);

    private final CarLog log;
    private final Runnable changed;
    private final TextView[] boxes = new TextView[2]; // paid, per litre
    private final String[] typed = {"", ""};
    private final boolean[] fresh = {true, true}; // the next key starts the number again
    private final TextView title, range, average, month, since, litres, full, save, undo, insurance, puc;
    private int at;
    private boolean isFull;

    FuelPanel(Context c, CarLog log, String paid, boolean filled, Runnable pump, Runnable changed) {
        super(c);
        this.log = log;
        this.changed = changed;
        isFull = filled;
        typed[0] = paid;
        java.util.List<Fuel.Fill> fills = log.fills();
        if (!fills.isEmpty()) typed[1] = plain(fills.get(fills.size() - 1).rate);
        if (!paid.isEmpty()) at = 1;
        setBackground(Ui.backdrop());
        setClickable(true); // nothing underneath gets the touches
        int gap = Ui.dp(c, 8);
        LinearLayout row = new LinearLayout(c);
        row.setPadding(gap * 2, gap, gap * 2, gap * 2);
        addView(row, new LayoutParams(-1, -1));

        LinearLayout left = column(c);
        row.addView(left, new LinearLayout.LayoutParams(0, -1, 1));
        title = Ui.text(c, "", 20, Color.WHITE, true);
        title.setGravity(Gravity.CENTER_VERTICAL);
        title.setOnClickListener(v -> {
            log.setFuel(log.fuel().equals("Petrol") ? "Diesel" : "Petrol");
            show();
        });
        left.addView(title, new LinearLayout.LayoutParams(-1, 0, 1));
        range = Ui.text(c, "", 34, Color.WHITE, false);
        average = Ui.text(c, "", 15, DIM, false);
        month = Ui.text(c, "", 15, DIM, false);
        since = Ui.text(c, "", 15, DIM, false);
        for (TextView t : new TextView[]{range, average, month, since}) left.addView(t);
        undo = button(c, "Undo last fill", TILE, () -> {
            log.undo();
            show();
        });
        add(left, undo, 0.8f, gap);
        insurance = button(c, "", TILE, () -> pick(CarLog.INSURANCE));
        puc = button(c, "", TILE, () -> pick(CarLog.PUC));
        add(left, insurance, 1, gap);
        add(left, puc, 1, gap);
        add(left, button(c, "Nearest pump", PICKED, () -> {
            close();
            pump.run();
        }), 1, gap);

        LinearLayout right = column(c);
        LinearLayout.LayoutParams beside = new LinearLayout.LayoutParams(0, -1, 1.2f);
        beside.leftMargin = gap * 3;
        row.addView(right, beside);
        LinearLayout top = new LinearLayout(c);
        top.setGravity(Gravity.CENTER_VERTICAL);
        litres = Ui.text(c, "", 16, DIM, false);
        top.addView(litres, new LinearLayout.LayoutParams(0, -2, 1));
        top.addView(button(c, "✕", TILE, this::close), new LinearLayout.LayoutParams(Ui.dp(c, 64), -1));
        right.addView(top, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout fields = new LinearLayout(c);
        for (int i = 0; i < 2; i++) {
            int me = i;
            boxes[i] = button(c, "", TILE, () -> {
                at = me;
                fresh[me] = true;
                show();
            });
            cell(fields, boxes[i], gap);
        }
        add(right, fields, 1.2f, gap);
        for (String keys : new String[]{"123", "456", "789", ".0⌫"}) {
            LinearLayout line = new LinearLayout(c);
            for (char k : keys.toCharArray()) cell(line, button(c, "" + k, TILE, () -> type(k)), gap);
            add(right, line, 1, gap);
        }
        LinearLayout end = new LinearLayout(c);
        full = button(c, "", TILE, () -> {
            isFull = !isFull;
            show();
        });
        save = button(c, "Save", GO, this::save);
        cell(end, full, gap);
        cell(end, save, gap);
        add(right, end, 1.1f, gap);
        show();
    }

    private void type(char k) {
        String s = typed[at];
        if (k == '⌫') s = s.isEmpty() ? s : s.substring(0, s.length() - 1);
        else {
            if (fresh[at]) s = "";
            if (k == '.' && s.contains(".") || s.length() >= 6) return;
            s += k;
        }
        fresh[at] = false;
        typed[at] = s;
        show();
    }

    private static float number(String s) {
        try {
            return Float.parseFloat(s);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private boolean ready() {
        // A wrong key is easy to hit in a car; these are far outside any real fill.
        float paid = number(typed[0]), rate = number(typed[1]);
        return paid >= 10 && paid <= 20000 && rate >= 40 && rate <= 300;
    }

    private void save() {
        if (!ready()) return;
        log.fill(number(typed[0]), number(typed[1]), isFull);
        typed[0] = "";
        isFull = false;
        at = 0;
        fresh[0] = fresh[1] = true;
        show();
    }

    private void pick(String paper) {
        LocalDate d = log.ends(paper) == null ? LocalDate.now() : log.ends(paper);
        new DatePickerDialog(getContext(), android.R.style.Theme_DeviceDefault_Dialog_Alert, (v, y, m, day) -> {
            log.setEnds(paper, LocalDate.of(y, m + 1, day));
            show();
        }, d.getYear(), d.getMonthValue() - 1, d.getDayOfMonth()).show();
    }

    private void show() {
        title.setText(log.fuel() + "  ⇄");
        int km = log.range();
        float kmpl = log.average();
        java.util.List<Fuel.Fill> fills = log.fills();
        range.setText(km < 0 ? "– km left" : "~" + km + " km left");
        average.setText(kmpl == 0 ? "Average shows after two full tanks" : String.format(Locale.ENGLISH, "%.1f km per litre", kmpl));
        month.setText(String.format(Locale.ENGLISH, "₹%,d this month", log.spentThisMonth()));
        since.setText(fills.isEmpty() ? "No fill saved yet"
                : (log.metres() - fills.get(fills.size() - 1).metres) / 1000 + " km since the last fill");
        undo.setVisibility(fills.isEmpty() ? INVISIBLE : VISIBLE);
        LocalDate i = log.ends(CarLog.INSURANCE), u = log.ends(CarLog.PUC);
        insurance.setText("Insurance: " + (i == null ? "set date" : CarLog.day(i)));
        puc.setText("PUC: " + (u == null ? "set date" : CarLog.day(u)));
        for (int n = 0; n < 2; n++) {
            boxes[n].setText("₹" + (typed[n].isEmpty() ? "–" : typed[n]) + (n == 0 ? " paid" : " / litre"));
            boxes[n].setBackground(Ui.flat(getContext(), 14, n == at ? PICKED : TILE));
        }
        litres.setText(ready() ? String.format(Locale.ENGLISH, "%.1f litres", number(typed[0]) / number(typed[1])) : "New fill");
        full.setText(isFull ? "✓ Full tank" : "Full tank?");
        full.setBackground(Ui.flat(getContext(), 14, isFull ? PICKED : TILE));
        save.setAlpha(ready() ? 1 : 0.4f);
        changed.run();
    }

    void close() {
        ViewGroup v = (ViewGroup) getParent();
        if (v != null) v.removeView(this);
    }

    private static String plain(float f) {
        return f == Math.round(f) ? "" + Math.round(f) : "" + f;
    }

    private static LinearLayout column(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    private static void add(LinearLayout column, android.view.View v, float weight, int gap) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, 0, weight);
        lp.topMargin = gap;
        column.addView(v, lp);
    }

    private static void cell(LinearLayout row, android.view.View v, int gap) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -1, 1);
        if (row.getChildCount() > 0) lp.leftMargin = gap;
        row.addView(v, lp);
    }

    private static TextView button(Context c, String s, int color, Runnable r) {
        TextView t = Ui.text(c, s, 17, Color.WHITE, true);
        t.setGravity(Gravity.CENTER);
        t.setBackground(Ui.flat(c, 14, color));
        t.setOnClickListener(v -> r.run());
        return t;
    }
}
