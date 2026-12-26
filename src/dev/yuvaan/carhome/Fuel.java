package dev.yuvaan.carhome;

import java.util.ArrayList;
import java.util.List;

// Fuel sums, from fills and the kilometres between them. No Android in here,
// so it can be tested on a computer.
final class Fuel {
    static final class Fill {
        final long time, metres; // when, and the GPS odometer then
        final float rupees, rate; // paid, and per litre
        final boolean full;

        Fill(long time, long metres, float rupees, float rate, boolean full) {
            this.time = time;
            this.metres = metres;
            this.rupees = rupees;
            this.rate = rate;
            this.full = full;
        }

        float litres() { return rupees / rate; }
    }

    // Averages look back this many full tanks, so a new route or season shows.
    private static final int TANKS = 3;
    // Less than this between two full tanks says little about the average.
    private static final int LEAST_KM = 50;

    private Fuel() {}

    // km per litre, or 0 when not known yet. Only from full tank to full tank:
    // that is when what went in is what was burnt.
    static float average(List<Fill> fills) {
        int last = -1, first = -1, seen = 0;
        for (int i = fills.size() - 1; i >= 0 && seen <= TANKS; i--) {
            if (!fills.get(i).full) continue;
            if (last < 0) last = i;
            first = i;
            seen++;
        }
        if (seen < 2) return 0;
        float litres = 0;
        for (int i = first + 1; i <= last; i++) litres += fills.get(i).litres();
        float km = (fills.get(last).metres - fills.get(first).metres) / 1000f;
        return km < LEAST_KM || litres <= 0 ? 0 : km / litres;
    }

    // km left in the tank, or -1 when not known yet.
    static int range(List<Fill> fills, long metres, float tank) {
        float average = average(fills);
        if (average == 0) return -1;
        float left = 0;
        long at = 0;
        boolean known = false;
        for (Fill f : fills) {
            if (known) left = Math.max(0, left - (f.metres - at) / 1000f / average);
            if (f.full) {
                left = tank;
                known = true;
            } else {
                left = Math.min(tank, left + f.litres());
            }
            at = f.metres;
        }
        return Math.max(0, Math.round(left * average - (metres - at) / 1000f));
    }

    static int spentSince(List<Fill> fills, long from) {
        float sum = 0;
        for (Fill f : fills) if (f.time >= from) sum += f.rupees;
        return Math.round(sum);
    }

    static String write(List<Fill> fills) {
        StringBuilder s = new StringBuilder();
        for (Fill f : fills) {
            s.append(f.time).append(',').append(f.metres).append(',').append(f.rupees).append(',')
                    .append(f.rate).append(',').append(f.full ? 1 : 0).append('\n');
        }
        return s.toString();
    }

    static List<Fill> read(String s) {
        List<Fill> out = new ArrayList<>();
        for (String line : s.split("\n")) {
            String[] p = line.split(",");
            if (p.length == 5) out.add(new Fill(Long.parseLong(p[0]), Long.parseLong(p[1]),
                    Float.parseFloat(p[2]), Float.parseFloat(p[3]), p[4].equals("1")));
        }
        return out;
    }
}
