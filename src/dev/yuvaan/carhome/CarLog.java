package dev.yuvaan.carhome;

import android.content.Context;
import android.content.SharedPreferences;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;

// What the box keeps about the car: kilometres driven (from GPS), fuel fills,
// when the papers run out, and when the car was last on. All of it stays here.
final class CarLog {
    static final String INSURANCE = "insurance", PUC = "puc";
    private static final String PREFS = "carlog", METRES = "metres", ON = "on", FILLS = "fills",
            TANK = "tank", FUEL = "fuel";
    private static final long SAVE_MS = 30 * 1000, SHORT_STOP_MS = 10 * 60 * 1000;
    private static final long TUNNEL_MS = 60 * 1000; // keep the last speed this long without GPS
    private static final int WARN_DAYS = 30;

    private final SharedPreferences p;
    private double metres;
    private long at, saved, heard;
    private int speed;

    CarLog(Context c) {
        p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        metres = p.getLong(METRES, 0);
    }

    // The car was on again within ten minutes: a petrol pump, a shop. A clock
    // that has gone back (a box that forgets the time) says nothing.
    static boolean shortStop(Context c) {
        long on = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong(ON, 0);
        long off = System.currentTimeMillis() - on;
        return on > 0 && off >= 0 && off < SHORT_STOP_MS;
    }

    // Called at least once a second. now: a clock that never jumps.
    void tick(int kmh, boolean driving, long now) {
        if (kmh >= 0) {
            speed = kmh;
            heard = now;
        }
        if (at > 0 && driving && now - heard < TUNNEL_MS) metres += speed / 3.6 * Math.min(3000, now - at) / 1000;
        at = now;
        if (now - saved < SAVE_MS) return;
        saved = now;
        p.edit().putLong(METRES, (long) metres).putLong(ON, System.currentTimeMillis()).apply();
    }

    long metres() { return (long) metres; }

    List<Fuel.Fill> fills() { return Fuel.read(p.getString(FILLS, "")); }

    void fill(float rupees, float rate, boolean full) {
        List<Fuel.Fill> f = fills();
        f.add(new Fuel.Fill(System.currentTimeMillis(), metres(), rupees, rate, full));
        p.edit().putString(FILLS, Fuel.write(f)).apply();
    }

    void undo() {
        List<Fuel.Fill> f = fills();
        if (!f.isEmpty()) f.remove(f.size() - 1);
        p.edit().putString(FILLS, Fuel.write(f)).apply();
    }

    float average() { return Fuel.average(fills()); }

    int range() { return Fuel.range(fills(), metres(), tank()); }

    int spentThisMonth() {
        Calendar c = Calendar.getInstance();
        c.set(Calendar.DAY_OF_MONTH, 1);
        c.set(Calendar.HOUR_OF_DAY, 0);
        c.set(Calendar.MINUTE, 0);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        return Fuel.spentSince(fills(), c.getTimeInMillis());
    }

    float tank() { return p.getFloat(TANK, 45); }

    void setTank(float litres) { p.edit().putFloat(TANK, litres).apply(); }

    String fuel() { return p.getString(FUEL, "Petrol"); }

    void setFuel(String name) { p.edit().putString(FUEL, name).apply(); }

    // The last day a paper is good for, or null.
    LocalDate ends(String paper) {
        String s = p.getString(paper, null);
        return s == null ? null : LocalDate.parse(s);
    }

    void setEnds(String paper, LocalDate day) { p.edit().putString(paper, day.toString()).apply(); }

    static String day(LocalDate d) { return d.format(DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)); }

    // The paper that needs seeing to first, or "" when none does.
    String warning() {
        LocalDate i = ends(INSURANCE), u = ends(PUC);
        boolean insurance = u == null || i != null && i.isBefore(u);
        LocalDate first = insurance ? i : u;
        if (first == null) return "";
        long left = ChronoUnit.DAYS.between(LocalDate.now(), first);
        String name = insurance ? "Insurance" : "PUC";
        if (left > WARN_DAYS) return "";
        if (left < 0) return name + " has expired";
        if (left == 0) return name + " ends today";
        return name + " ends in " + left + (left == 1 ? " day" : " days");
    }
}
