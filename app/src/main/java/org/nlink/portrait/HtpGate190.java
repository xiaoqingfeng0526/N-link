package org.nlink.portrait;

/** Only applies to the separately requested, local three-channel Preview variant. */
final class HtpGate190 {
    private HtpGate190() {}
    static boolean accepts(String model, int side, int channels) {
        return channels == 3 && ((side == 832 && ("textured".equals(model) || "neutral_gray".equals(model)))
                || (side == 512 && "face_skin_unify".equals(model)));
    }
    static String denial(boolean configured, int capacity, int thermal,
                         long initial, long current, boolean cancelled) {
        if (cancelled) return "Cancelled";
        if (initial != current) return "Epoch";
        if (!configured) return "Config";
        if (capacity < 1 || capacity > 2) return "Pressure";
        if (thermal < 0 || thermal > 2) return "Thermal";
        return null;
    }
}
