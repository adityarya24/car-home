package dev.yuvaan.carhome;

// What the engine says at one moment. NaN or -1: the car did not say.
final class Engine {
    static final int OK = 0, SOON = 1, BAD = 2; // how a reading looks

    int kmh = -1, rpm = -1, load = -1;
    float coolant = Float.NaN, intake = Float.NaN, volts = Float.NaN, boost = Float.NaN; // °C, °C, V, bar
    float litresPerHour = Float.NaN;
    String[] faults = {}; // "P0401"
    boolean demo;

    boolean running() {
        return rpm > 300;
    }

    // km per litre right now; NaN when unknown, or when standing still.
    float kmpl() {
        return kmh < 5 || !(litresPerHour > 0.1f) ? Float.NaN : Math.min(99, kmh / litresPerHour);
    }

    int heat() {
        return coolant >= 112 ? BAD : coolant >= 105 ? SOON : OK;
    }

    String heatWord() {
        return Float.isNaN(coolant) ? "" : coolant >= 112 ? "Too hot, stop safely" : coolant >= 105 ? "Running hot"
                : coolant < 65 ? "Warming up" : "Normal";
    }

    // Charging holds a running car above 13 V; the battery alone sits near 12.6.
    int battery() {
        if (Float.isNaN(volts)) return OK;
        if (running()) return volts < 12.4f || volts > 15.2f ? BAD : volts < 13 ? SOON : OK;
        return volts < 11.8f ? BAD : volts < 12.2f ? SOON : OK;
    }

    String batteryWord() {
        if (Float.isNaN(volts)) return "";
        if (running()) return volts > 15.2f ? "Too high" : volts < 13 ? "Not charging well" : "Charging";
        return volts < 12.2f ? "Low" : "Good";
    }

    // The codes a diesel throws most, in plain words.
    static String meaning(String code) {
        switch (code) {
            case "P0087": return "Fuel rail pressure too low";
            case "P0101": return "Air flow sensor reading is off";
            case "P0234": return "Turbo pressure too high";
            case "P0299": return "Turbo pressure too low";
            case "P0380": return "Glow plug circuit";
            case "P0401": return "Exhaust gas valve (EGR): low flow";
            case "P0562": return "Battery voltage low";
            default:
                return code.startsWith("P") ? "Engine or gearbox fault" : code.startsWith("C") ? "Chassis fault"
                        : code.startsWith("B") ? "Body fault" : "Network fault";
        }
    }

    // A made-up minute of driving, to look at the screen without a car.
    static Engine demo(float t) {
        Engine e = new Engine();
        e.demo = true;
        float at = t % 60, v = at < 5 ? 0 : at < 24 ? 62 * ease((at - 5) / 19) : at < 38 ? 62 + 2 * (float) Math.sin(at)
                : at < 45 ? 62 + 24 * ease((at - 38) / 7) : at < 56 ? 86 * (1 - ease((at - 45) / 11)) : 0;
        boolean pulling = at > 5 && at < 24 || at > 38 && at < 45, braking = at > 45;
        float[] upTo = {18, 34, 50, 70, 999}, perKmh = {125, 68, 46, 34, 27};
        int gear = 0;
        while (v > upTo[gear]) gear++;
        e.kmh = Math.round(v);
        e.rpm = Math.round(Math.max(830 + 12 * (float) Math.sin(t * 5), v * perKmh[gear]));
        e.load = pulling ? 68 : braking ? 0 : v < 1 ? 17 : 31;
        e.boost = pulling ? 0.9f : v < 1 || braking ? 0 : 0.3f;
        e.litresPerHour = pulling ? 7.5f : braking ? 0.05f : v < 1 ? 0.6f : 2.9f;
        e.coolant = Math.min(89, 60 + t * 0.6f);
        e.intake = 34;
        e.volts = 14.1f + 0.05f * (float) Math.sin(t);
        if (t > 25) e.faults = new String[]{"P0401"};
        return e;
    }

    private static float ease(float x) {
        x = Math.max(0, Math.min(1, x));
        return x * x * (3 - 2 * x);
    }
}
